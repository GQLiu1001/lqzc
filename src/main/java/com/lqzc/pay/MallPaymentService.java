package com.lqzc.pay;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.lqzc.common.constant.LogConstant;
import com.lqzc.common.domain.*;
import com.lqzc.common.exception.LianqingException;
import com.lqzc.common.resp.MallPayStatusResp;
import com.lqzc.service.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * C 端统一支付、回调幂等、主动查单兜底与逆向退款服务。
 * <p>
 * 核心保障：
 * 1. 下单支付先落 {@code order_payment(payStatus=0)} 并向支付网关建单，返回收银台地址；
 * 2. 异步回调严格执行 RSA2 验签 + 金额校验 + 乐观锁幂等流转，并发重复回调只扣一次库存、写一条流水；
 * 3. 查询状态时若订单仍未付，自动向网关发起 {@code queryTrade} 主动查单，兜底异步回调丢失；
 * 4. 退款时联动网关退款 + 回补实物库存 + 写正向库存流水 + 退还优惠券与积分。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MallPaymentService {

    private static final int MAX_RETRY = 3;

    private final PaymentGateway paymentGateway;
    private final OrderInfoService orderInfoService;
    private final OrderDetailService orderDetailService;
    private final OrderPaymentService orderPaymentService;
    private final OrderStatusHistoryService orderStatusHistoryService;
    private final InventoryItemService inventoryItemService;
    private final InventoryLogService inventoryLogService;
    private final CustomerCouponService customerCouponService;
    private final LoyaltyPointsAccountService pointsAccountService;
    private final LoyaltyPointsLogService pointsLogService;
    private final StockReservationService stockReservationService;

    public record CreatePaymentResult(
            String orderNo,
            String tradeNo,
            BigDecimal payAmount,
            String cashierUrl,
            String provider,
            Integer payStatus
    ) {}

    public record NotifyOutcome(
            boolean accepted,
            boolean idempotentHit,
            String message
    ) {}

    /**
     * 发起支付（创建待支付流水单并获取网关收银台链接）。
     */
    @Transactional(rollbackFor = Exception.class)
    public CreatePaymentResult createPayment(Long customerId, String orderNo, Integer channel) {
        OrderInfo order = orderInfoService.getOne(
                new LambdaQueryWrapper<OrderInfo>()
                        .eq(OrderInfo::getOrderNo, orderNo)
                        .eq(OrderInfo::getCustomerId, customerId)
        );
        if (order == null) {
            throw new LianqingException("订单不存在");
        }
        if (order.getOrderStatus() != null && order.getOrderStatus() != 0) {
            throw new LianqingException("当前订单状态不可支付");
        }
        if (order.getPayStatus() != null && order.getPayStatus() == 1) {
            throw new LianqingException("订单已支付，请勿重复付款");
        }

        int payChannel = channel != null ? channel : 2;
        BigDecimal payAmount = order.getPayableAmount() != null ? order.getPayableAmount() : order.getTotalPrice();
        PaymentGateway.CreateTradeResult trade = paymentGateway.createTrade(
                order.getOrderNo(), payAmount, "陶选商城订单 " + order.getOrderNo()
        );

        OrderPayment existing = orderPaymentService.getOne(
                new LambdaQueryWrapper<OrderPayment>()
                        .eq(OrderPayment::getOrderId, order.getId())
                        .orderByDesc(OrderPayment::getId)
                        .last("LIMIT 1")
        );
        Date now = new Date();
        if (existing == null) {
            OrderPayment payment = new OrderPayment();
            payment.setOrderId(order.getId());
            payment.setPayChannel(payChannel);
            payment.setPayAmount(payAmount);
            payment.setTransactionNo(trade.tradeNo());
            payment.setPayStatus(0);
            payment.setCreateTime(now);
            payment.setUpdateTime(now);
            orderPaymentService.save(payment);
        } else if (existing.getPayStatus() != null && existing.getPayStatus() == 0) {
            existing.setPayChannel(payChannel);
            existing.setTransactionNo(trade.tradeNo());
            existing.setUpdateTime(now);
            orderPaymentService.updateById(existing);
        }

        return new CreatePaymentResult(
                order.getOrderNo(),
                trade.tradeNo(),
                payAmount,
                trade.cashierUrl(),
                trade.provider(),
                0
        );
    }

    /**
     * 处理支付宝异步回调（RSA2 验签 -> 金额核对 -> 幂等落库扣库存）。
     */
    @Transactional(rollbackFor = Exception.class)
    public NotifyOutcome handleAlipayNotify(Map<String, String> params) {
        if (!paymentGateway.verifyNotify(params)) {
            log.warn("[PayNotify] RSA2 验签失败，拒绝非法回调: outTradeNo={}",
                    params != null ? params.get("out_trade_no") : null);
            return new NotifyOutcome(false, false, "RSA2 验签失败");
        }

        String tradeStatus = params.get("trade_status");
        if (!"TRADE_SUCCESS".equals(tradeStatus) && !"TRADE_FINISHED".equals(tradeStatus)) {
            return new NotifyOutcome(true, true, "忽略非成功态通知: " + tradeStatus);
        }

        String outTradeNo = params.get("out_trade_no");
        String tradeNo = params.get("trade_no");
        String totalAmountStr = params.get("total_amount");

        OrderInfo order = orderInfoService.getOne(
                new LambdaQueryWrapper<OrderInfo>().eq(OrderInfo::getOrderNo, outTradeNo)
        );
        if (order == null) {
            log.warn("[PayNotify] 未找到对应订单: outTradeNo={}", outTradeNo);
            return new NotifyOutcome(false, false, "订单不存在");
        }

        BigDecimal expectedAmount = order.getPayableAmount() != null ? order.getPayableAmount() : order.getTotalPrice();
        if (totalAmountStr == null || expectedAmount == null
                || new BigDecimal(totalAmountStr).compareTo(expectedAmount) != 0) {
            log.warn("[PayNotify] 回调金额与订单应付金额不一致: outTradeNo={}, notifyAmount={}, expected={}",
                    outTradeNo, totalAmountStr, expectedAmount);
            return new NotifyOutcome(false, false, "回调金额校验失败");
        }

        return completePaidOrder(order, tradeNo, 2, "支付宝异步回调确认支付");
    }

    /**
     * 幂等完成订单支付（供异步回调、主动查单兜底、关单防掉单补单三处共用）。
     */
    @Transactional(rollbackFor = Exception.class)
    public NotifyOutcome completePaidOrder(OrderInfo order, String tradeNo, int payChannel, String sourceDesc) {
        if (order.getPayStatus() != null && order.getPayStatus() == 1) {
            log.info("[PayComplete] 幂等命中，订单已支付: orderNo={}, tradeNo={}", order.getOrderNo(), tradeNo);
            return new NotifyOutcome(true, true, "幂等命中：订单已支付");
        }

        // 1. 先用乐观锁抢占订单状态流转权（并发重复回调只会有一个线程更新成功！）
        Date payTime = new Date();
        int currentVersion = order.getVersion() == null ? 0 : order.getVersion();
        boolean orderUpdated = orderInfoService.update(
                new LambdaUpdateWrapper<OrderInfo>()
                        .eq(OrderInfo::getId, order.getId())
                        .eq(OrderInfo::getOrderStatus, 0)
                        .eq(OrderInfo::getPayStatus, 0)
                        .eq(OrderInfo::getVersion, currentVersion)
                        .set(OrderInfo::getOrderStatus, 1)
                        .set(OrderInfo::getPayStatus, 1)
                        .set(OrderInfo::getPayChannel, payChannel)
                        .set(OrderInfo::getPayTime, payTime)
                        .set(OrderInfo::getUpdateTime, payTime)
                        .set(OrderInfo::getVersion, currentVersion + 1)
        );
        if (!orderUpdated) {
            OrderInfo latest = orderInfoService.getById(order.getId());
            if (latest != null && latest.getPayStatus() != null && latest.getPayStatus() == 1) {
                log.info("[PayComplete] 并发重复回调被乐观锁幂等拦截: orderNo={}", order.getOrderNo());
                return new NotifyOutcome(true, true, "并发幂等命中：订单已支付");
            }
            return new NotifyOutcome(false, false, "订单状态已关闭或不可支付");
        }

        // 2. 乐观锁扣减实物库存并写入负向出库流水
        List<OrderDetail> details = orderDetailService.list(
                new LambdaQueryWrapper<OrderDetail>().eq(OrderDetail::getOrderId, order.getId())
        );
        for (OrderDetail detail : details) {
            if (!deductStockWithRetry(detail.getItemId(), detail.getAmount())) {
                throw new LianqingException("库存扣减失败，请稍后重试");
            }
            InventoryItem item = inventoryItemService.getById(detail.getItemId());
            if (item != null) {
                InventoryLog logRecord = new InventoryLog();
                logRecord.setItemId(detail.getItemId());
                logRecord.setAmountChange(-Math.abs(detail.getAmount()));
                logRecord.setLogType(LogConstant.OUTBOUND);
                logRecord.setSourceWarehouse(item.getWarehouseNum());
                logRecord.setRemark("订单" + order.getOrderNo() + "线上支付出库");
                logRecord.setCreateTime(payTime);
                logRecord.setUpdateTime(payTime);
                inventoryLogService.save(logRecord);
            }
        }

        // 3. 更新或补写 order_payment 支付单为已支付
        OrderPayment payment = orderPaymentService.getOne(
                new LambdaQueryWrapper<OrderPayment>()
                        .eq(OrderPayment::getOrderId, order.getId())
                        .orderByDesc(OrderPayment::getId)
                        .last("LIMIT 1")
        );
        if (payment != null) {
            payment.setPayStatus(1);
            payment.setPayChannel(payChannel);
            if (tradeNo != null && !tradeNo.isBlank()) {
                payment.setTransactionNo(tradeNo);
            }
            payment.setUpdateTime(payTime);
            orderPaymentService.updateById(payment);
        } else {
            OrderPayment created = new OrderPayment();
            created.setOrderId(order.getId());
            created.setPayChannel(payChannel);
            created.setPayAmount(order.getPayableAmount() != null ? order.getPayableAmount() : order.getTotalPrice());
            created.setTransactionNo(tradeNo);
            created.setPayStatus(1);
            created.setCreateTime(payTime);
            created.setUpdateTime(payTime);
            orderPaymentService.save(created);
        }

        // 4. 写入订单状态历史并在事务提交后确认 Redis 占位
        saveOrderStatusHistory(order.getId(), 0, 1, sourceDesc + (tradeNo != null ? "（交易号：" + tradeNo + "）" : ""));
        confirmStockHoldAfterCommit(order, details);

        log.info("[PayComplete] 订单支付落库完成: orderNo={}, tradeNo={}, source={}",
                order.getOrderNo(), tradeNo, sourceDesc);
        return new NotifyOutcome(true, false, "支付成功");
    }

    /**
     * 查询支付状态；若本地未付，则主动向支付网关查单（兜底异步回调丢失）。
     */
    @Transactional(rollbackFor = Exception.class)
    public MallPayStatusResp queryAndSyncStatus(Long customerId, String orderNo) {
        OrderInfo order = orderInfoService.getOne(
                new LambdaQueryWrapper<OrderInfo>()
                        .eq(OrderInfo::getOrderNo, orderNo)
                        .eq(OrderInfo::getCustomerId, customerId)
        );
        if (order == null) {
            throw new LianqingException("订单不存在");
        }

        // 若本地仍处于待支付，主动向网关查单；若网关侧已付款则自动补单！
        if ((order.getPayStatus() == null || order.getPayStatus() == 0)
                && (order.getOrderStatus() == null || order.getOrderStatus() == 0)) {
            PaymentGateway.TradeQueryResult remote = paymentGateway.queryTrade(orderNo);
            if (remote.status() == PaymentGateway.TradeStatus.TRADE_SUCCESS) {
                log.info("[PayQuerySync] 主动查单发现网关已支付，触发自动补单: orderNo={}, tradeNo={}",
                        orderNo, remote.tradeNo());
                completePaidOrder(order, remote.tradeNo(), 2, "主动查单兜底补单");
                order = orderInfoService.getById(order.getId());
            }
        }

        OrderPayment payment = orderPaymentService.getOne(
                new LambdaQueryWrapper<OrderPayment>()
                        .eq(OrderPayment::getOrderId, order.getId())
                        .orderByDesc(OrderPayment::getId)
                        .last("LIMIT 1")
        );

        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        MallPayStatusResp resp = new MallPayStatusResp();
        resp.setOrderNo(order.getOrderNo());
        resp.setPayStatus(order.getPayStatus());
        resp.setPayTime(order.getPayTime() != null ? sdf.format(order.getPayTime()) : null);
        resp.setTransactionNo(payment != null ? payment.getTransactionNo() : null);
        return resp;
    }

    /**
     * 供超时关单防掉单调用：网关侧已支付时执行补单。
     */
    @Transactional(rollbackFor = Exception.class)
    public void compensatePaidOrder(OrderInfo order, String tradeNo) {
        completePaidOrder(order, tradeNo, 2, "超时关单拦截到卡点支付，自动补单");
    }

    /**
     * 已支付订单逆向退款闭环：网关退款 -> 更新支付单/订单 -> 乐观锁回补库存与正向流水 -> 退券退积分。
     */
    @Transactional(rollbackFor = Exception.class)
    public PaymentGateway.RefundTradeResult refundOrder(Long customerId, String orderNo, String reason) {
        OrderInfo order = orderInfoService.getOne(
                new LambdaQueryWrapper<OrderInfo>()
                        .eq(OrderInfo::getOrderNo, orderNo)
                        .eq(customerId != null, OrderInfo::getCustomerId, customerId)
        );
        if (order == null) {
            throw new LianqingException("订单不存在");
        }
        if (order.getPayStatus() == null || order.getPayStatus() != 1) {
            throw new LianqingException("只有已支付订单可以申请退款");
        }

        BigDecimal refundAmount = order.getPayableAmount() != null ? order.getPayableAmount() : order.getTotalPrice();
        String safeReason = (reason == null || reason.isBlank()) ? "客户申请退款" : reason.trim();
        PaymentGateway.RefundTradeResult refundResult = paymentGateway.refundTrade(orderNo, refundAmount, safeReason);
        if (!refundResult.refunded()) {
            throw new LianqingException("网关退款失败: " + refundResult.message());
        }

        Date now = new Date();
        int currentVersion = order.getVersion() == null ? 0 : order.getVersion();
        Integer oldStatus = order.getOrderStatus();
        boolean updated = orderInfoService.update(
                new LambdaUpdateWrapper<OrderInfo>()
                        .eq(OrderInfo::getId, order.getId())
                        .eq(OrderInfo::getPayStatus, 1)
                        .eq(OrderInfo::getVersion, currentVersion)
                        .set(OrderInfo::getOrderStatus, 4)
                        .set(OrderInfo::getPayStatus, 2)
                        .set(OrderInfo::getCancelReason, "已退款: " + safeReason)
                        .set(OrderInfo::getUpdateTime, now)
                        .set(OrderInfo::getVersion, currentVersion + 1)
        );
        if (!updated) {
            throw new LianqingException("订单状态已变更，请勿重复退款");
        }

        // 更新支付单状态为 4=已退款
        orderPaymentService.update(
                new LambdaUpdateWrapper<OrderPayment>()
                        .eq(OrderPayment::getOrderId, order.getId())
                        .set(OrderPayment::getPayStatus, 4)
                        .set(OrderPayment::getUpdateTime, now)
        );

        // 回补实物库存并记录正向入库流水
        List<OrderDetail> details = orderDetailService.list(
                new LambdaQueryWrapper<OrderDetail>().eq(OrderDetail::getOrderId, order.getId())
        );
        for (OrderDetail detail : details) {
            restoreStockWithRetry(detail.getItemId(), detail.getAmount());
            InventoryItem item = inventoryItemService.getById(detail.getItemId());
            if (item != null) {
                InventoryLog logRecord = new InventoryLog();
                logRecord.setItemId(detail.getItemId());
                logRecord.setAmountChange(Math.abs(detail.getAmount()));
                logRecord.setLogType(LogConstant.INBOUND);
                logRecord.setTargetWarehouse(item.getWarehouseNum());
                logRecord.setRemark("订单" + order.getOrderNo() + "退款回补库存（退款单：" + refundResult.refundNo() + "）");
                logRecord.setCreateTime(now);
                logRecord.setUpdateTime(now);
                inventoryLogService.save(logRecord);
            }
        }

        // 退还优惠券与积分
        refundCoupon(order);
        refundPoints(order);
        saveOrderStatusHistory(order.getId(), oldStatus, 4, "退款成功（退款单：" + refundResult.refundNo() + "），原因：" + safeReason);

        log.info("[PayRefund] 订单退款与库存回补完成: orderNo={}, refundNo={}", orderNo, refundResult.refundNo());
        return refundResult;
    }

    private boolean deductStockWithRetry(Long itemId, int amount) {
        for (int i = 0; i < MAX_RETRY; i++) {
            InventoryItem item = inventoryItemService.getById(itemId);
            if (item == null) {
                throw new LianqingException("商品不存在");
            }
            if (item.getTotalAmount() < amount) {
                throw new LianqingException("商品 " + item.getModel() + " 库存不足");
            }
            int version = item.getVersion() == null ? 0 : item.getVersion();
            boolean success = inventoryItemService.update(
                    new LambdaUpdateWrapper<InventoryItem>()
                            .eq(InventoryItem::getId, itemId)
                            .eq(InventoryItem::getVersion, version)
                            .set(InventoryItem::getTotalAmount, item.getTotalAmount() - amount)
                            .set(InventoryItem::getVersion, version + 1)
                            .set(InventoryItem::getUpdateTime, new Date())
            );
            if (success) {
                return true;
            }
        }
        return false;
    }

    private void restoreStockWithRetry(Long itemId, int amount) {
        for (int i = 0; i < MAX_RETRY; i++) {
            InventoryItem item = inventoryItemService.getById(itemId);
            if (item == null) {
                return;
            }
            int version = item.getVersion() == null ? 0 : item.getVersion();
            boolean success = inventoryItemService.update(
                    new LambdaUpdateWrapper<InventoryItem>()
                            .eq(InventoryItem::getId, itemId)
                            .eq(InventoryItem::getVersion, version)
                            .set(InventoryItem::getTotalAmount, item.getTotalAmount() + amount)
                            .set(InventoryItem::getVersion, version + 1)
                            .set(InventoryItem::getUpdateTime, new Date())
            );
            if (success) {
                return;
            }
        }
        throw new LianqingException("退款回补库存冲突，请稍后重试");
    }

    private void refundCoupon(OrderInfo order) {
        if (order.getCouponId() == null) {
            return;
        }
        customerCouponService.update(
                new LambdaUpdateWrapper<CustomerCoupon>()
                        .eq(CustomerCoupon::getId, order.getCouponId())
                        .eq(CustomerCoupon::getUsedOrderId, order.getId())
                        .set(CustomerCoupon::getStatus, 0)
                        .set(CustomerCoupon::getUsedOrderId, null)
                        .set(CustomerCoupon::getUseTime, null)
        );
    }

    private void refundPoints(OrderInfo order) {
        if (order.getPointsUsed() == null || order.getPointsUsed() <= 0) {
            return;
        }
        LoyaltyPointsAccount account = pointsAccountService.getOne(
                new LambdaQueryWrapper<LoyaltyPointsAccount>()
                        .eq(LoyaltyPointsAccount::getCustomerId, order.getCustomerId())
        );
        if (account == null) {
            return;
        }
        int newBalance = (account.getBalance() == null ? 0 : account.getBalance()) + order.getPointsUsed();
        account.setBalance(newBalance);
        account.setUpdateTime(new Date());
        pointsAccountService.updateById(account);

        LoyaltyPointsLog logRecord = new LoyaltyPointsLog();
        logRecord.setCustomerId(order.getCustomerId());
        logRecord.setChangeAmount(order.getPointsUsed());
        logRecord.setBalanceAfter(newBalance);
        logRecord.setSourceType(4);
        logRecord.setOrderId(order.getId());
        logRecord.setRemark("订单退款退还积分: " + order.getOrderNo());
        logRecord.setCreateTime(new Date());
        pointsLogService.save(logRecord);
    }

    private void saveOrderStatusHistory(Long orderId, Integer fromStatus, Integer toStatus, String remark) {
        OrderStatusHistory history = new OrderStatusHistory();
        history.setOrderId(orderId);
        history.setFromStatus(fromStatus);
        history.setToStatus(toStatus);
        history.setRemark(remark);
        history.setCreateTime(new Date());
        orderStatusHistoryService.save(history);
    }

    private void confirmStockHoldAfterCommit(OrderInfo order, List<OrderDetail> details) {
        List<Long> itemIds = details.stream().map(OrderDetail::getItemId).toList();
        Runnable confirm = () -> stockReservationService.confirmAll(order.getOrderNo(), itemIds);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    confirm.run();
                }
            });
        } else {
            confirm.run();
        }
    }
}
