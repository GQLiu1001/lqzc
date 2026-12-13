package com.lqzc.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.lqzc.common.domain.CustomerCoupon;
import com.lqzc.common.domain.LoyaltyPointsAccount;
import com.lqzc.common.domain.LoyaltyPointsLog;
import com.lqzc.common.domain.OrderInfo;
import com.lqzc.common.domain.OrderStatusHistory;
import com.lqzc.pay.MallPaymentService;
import com.lqzc.pay.PaymentGateway;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Date;

/** 到期关闭未支付订单，并在事务提交后归还 Redis 可售库存。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OrderReservationTimeoutService {

    private final OrderInfoService orderInfoService;
    private final OrderStatusHistoryService orderStatusHistoryService;
    private final CustomerCouponService customerCouponService;
    private final LoyaltyPointsAccountService pointsAccountService;
    private final LoyaltyPointsLogService pointsLogService;
    private final StockReservationService stockReservationService;
    private final ObjectProvider<PaymentGateway> paymentGatewayProvider;
    private final ObjectProvider<MallPaymentService> mallPaymentServiceProvider;

    @Transactional(rollbackFor = Exception.class)
    public void expire(String rawMessage) {
        StockReservationService.ExpirationMessage message =
                stockReservationService.parseExpirationMessage(rawMessage);
        OrderInfo order = orderInfoService.getOne(
                new LambdaQueryWrapper<OrderInfo>().eq(OrderInfo::getOrderNo, message.orderNo())
        );

        // 创建订单前宕机或事务回滚留下的孤儿占位，可直接按消息中的商品 ID 幂等释放。
        if (order == null) {
            stockReservationService.releaseAll(message.orderNo(), message.itemIds());
            return;
        }

        // 支付已经成功，只清理 hold；共享可售库存已经在预占时扣减，不能归还。
        if (order.getPayStatus() != null && order.getPayStatus() == 1) {
            stockReservationService.confirmAll(message.orderNo(), message.itemIds());
            return;
        }

        // 被其他流程取消的未支付订单需要归还；其他进行中状态不在这里修改。
        if (order.getOrderStatus() != null && order.getOrderStatus() != 0) {
            stockReservationService.releaseAll(message.orderNo(), message.itemIds());
            return;
        }

        // 防卡点支付掉单：关单前先向支付网关发起关单；若网关侧反馈用户已付款，则反向补单而非误关！
        PaymentGateway gateway = paymentGatewayProvider.getIfAvailable();
        if (gateway != null) {
            PaymentGateway.CloseTradeResult closeResult = gateway.closeTrade(order.getOrderNo());
            if (closeResult.alreadyPaid()) {
                log.warn("超时关单前检测到卡点支付成功，转为自动补单: orderNo={}, tradeNo={}",
                        order.getOrderNo(), closeResult.tradeNo());
                MallPaymentService paymentService = mallPaymentServiceProvider.getIfAvailable();
                if (paymentService != null) {
                    paymentService.compensatePaidOrder(order, closeResult.tradeNo());
                }
                return;
            }
        }

        int currentVersion = order.getVersion() == null ? 0 : order.getVersion();
        boolean cancelled = orderInfoService.update(
                new LambdaUpdateWrapper<OrderInfo>()
                        .eq(OrderInfo::getId, order.getId())
                        .eq(OrderInfo::getOrderStatus, 0)
                        .eq(OrderInfo::getPayStatus, 0)
                        .eq(OrderInfo::getVersion, currentVersion)
                        .set(OrderInfo::getOrderStatus, 4)
                        .set(OrderInfo::getCancelReason, "待支付超时自动取消")
                        .set(OrderInfo::getUpdateTime, new Date())
                        .set(OrderInfo::getVersion, currentVersion + 1)
        );
        if (!cancelled) {
            log.info("库存占位到期时订单状态已变化: orderNo={}", message.orderNo());
            return;
        }

        OrderStatusHistory history = new OrderStatusHistory();
        history.setOrderId(order.getId());
        history.setFromStatus(0);
        history.setToStatus(4);
        history.setRemark("待支付超时自动取消");
        history.setCreateTime(new Date());
        orderStatusHistoryService.save(history);

        refundCoupon(order);
        refundPoints(order);

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                stockReservationService.releaseAll(message.orderNo(), message.itemIds());
            }
        });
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

        int points = order.getPointsUsed();
        account.setBalance(account.getBalance() + points);
        account.setTotalSpent(Math.max(0, (account.getTotalSpent() == null ? 0 : account.getTotalSpent()) - points));
        account.setUpdateTime(new Date());
        pointsAccountService.updateById(account);

        LoyaltyPointsLog pointsLog = new LoyaltyPointsLog();
        pointsLog.setCustomerId(order.getCustomerId());
        pointsLog.setChangeAmount(points);
        pointsLog.setBalanceAfter(account.getBalance());
        pointsLog.setSourceType(2);
        pointsLog.setOrderId(order.getId());
        pointsLog.setRemark("订单超时取消退还积分");
        pointsLog.setCreateTime(new Date());
        pointsLogService.save(pointsLog);
    }
}
