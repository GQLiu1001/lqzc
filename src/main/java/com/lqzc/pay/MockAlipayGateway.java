package com.lqzc.pay;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本地仿真支付宝网关实现：
 * - 完整复现下单、RSA2 加签/验签、主动查单、关单防卡点掉单、退款全流程；
 * - 配合 {@link MockAlipayController} 支持一键注入「正常回调 / 并发重复回调 / 回调丢失 / 签名篡改」等真实故障场景。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class MockAlipayGateway implements PaymentGateway {

    public static final String APP_ID = "mock-alipay-taoxuan-2026";

    private final Rsa2Signer rsa2Signer;
    private final ConcurrentHashMap<String, MockTrade> trades = new ConcurrentHashMap<>();

    @Data
    public static class MockTrade {
        private final String outTradeNo;
        private final String tradeNo;
        private final BigDecimal totalAmount;
        private final String subject;
        private final Date createdAt;
        private volatile TradeStatus status;
        private volatile Date paidAt;
        private volatile String refundNo;
        private volatile Date refundedAt;
        private volatile String lastSimulateMode;
    }

    @Override
    public String providerName() {
        return "mock-alipay";
    }

    @Override
    public CreateTradeResult createTrade(String outTradeNo, BigDecimal totalAmount, String subject) {
        MockTrade trade = trades.computeIfAbsent(outTradeNo, key -> {
            String tradeNo = "ZFB" + new SimpleDateFormat("yyyyMMddHHmmss").format(new Date())
                    + UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase();
            MockTrade created = new MockTrade(key, tradeNo, totalAmount, subject, new Date());
            created.setStatus(TradeStatus.WAIT_BUYER_PAY);
            return created;
        });
        String cashierUrl = "/mock-pay/cashier.html?outTradeNo=" + outTradeNo;
        log.info("[MockAlipay] 创建仿真交易: outTradeNo={}, tradeNo={}, amount={}",
                outTradeNo, trade.getTradeNo(), totalAmount);
        return new CreateTradeResult(outTradeNo, trade.getTradeNo(), trade.getTotalAmount(), cashierUrl, providerName());
    }

    @Override
    public boolean verifyNotify(Map<String, String> params) {
        if (params == null || !APP_ID.equals(params.get("app_id"))) {
            return false;
        }
        return rsa2Signer.verify(params);
    }

    @Override
    public TradeQueryResult queryTrade(String outTradeNo) {
        MockTrade trade = trades.get(outTradeNo);
        if (trade == null) {
            return new TradeQueryResult(outTradeNo, null, TradeStatus.NOT_FOUND, null);
        }
        return new TradeQueryResult(outTradeNo, trade.getTradeNo(), trade.getStatus(), trade.getTotalAmount());
    }

    @Override
    public synchronized CloseTradeResult closeTrade(String outTradeNo) {
        MockTrade trade = trades.get(outTradeNo);
        if (trade == null) {
            return new CloseTradeResult(true, false, null, "网关侧无交易记录，可直接关单");
        }
        if (trade.getStatus() == TradeStatus.TRADE_SUCCESS) {
            // 卡点支付场景：用户刚刚付款成功，禁止关单，提示业务层反向补单！
            return new CloseTradeResult(false, true, trade.getTradeNo(), "用户已完成支付，禁止关单，请执行补单");
        }
        if (trade.getStatus() == TradeStatus.WAIT_BUYER_PAY) {
            trade.setStatus(TradeStatus.TRADE_CLOSED);
        }
        return new CloseTradeResult(true, false, trade.getTradeNo(), "交易已关闭");
    }

    @Override
    public synchronized RefundTradeResult refundTrade(String outTradeNo, BigDecimal refundAmount, String reason) {
        MockTrade trade = trades.get(outTradeNo);
        if (trade != null && trade.getStatus() == TradeStatus.TRADE_REFUNDED) {
            return new RefundTradeResult(true, trade.getRefundNo(), refundAmount, "幂等返回：该交易已完成退款");
        }
        String refundNo = "RF" + new SimpleDateFormat("yyyyMMddHHmmss").format(new Date())
                + UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase();
        if (trade != null) {
            trade.setStatus(TradeStatus.TRADE_REFUNDED);
            trade.setRefundNo(refundNo);
            trade.setRefundedAt(new Date());
        }
        log.info("[MockAlipay] 退款成功: outTradeNo={}, refundNo={}, amount={}, reason={}",
                outTradeNo, refundNo, refundAmount, reason);
        return new RefundTradeResult(true, refundNo, refundAmount, "退款成功");
    }

    public MockTrade getTrade(String outTradeNo) {
        return trades.get(outTradeNo);
    }

    /**
     * 在仿真网关侧标记支付成功并生成标准 RSA2 签名回调参数。
     */
    public synchronized Map<String, String> markPaidAndBuildNotifyParams(String outTradeNo, String mode) {
        MockTrade trade = trades.get(outTradeNo);
        if (trade == null) {
            throw new IllegalArgumentException("仿真交易不存在: " + outTradeNo);
        }
        if (trade.getStatus() == TradeStatus.TRADE_CLOSED) {
            throw new IllegalStateException("交易已关闭，无法支付: " + outTradeNo);
        }
        trade.setStatus(TradeStatus.TRADE_SUCCESS);
        if (trade.getPaidAt() == null) {
            trade.setPaidAt(new Date());
        }
        trade.setLastSimulateMode(mode);

        Map<String, String> params = new LinkedHashMap<>();
        params.put("app_id", APP_ID);
        params.put("out_trade_no", trade.getOutTradeNo());
        params.put("trade_no", trade.getTradeNo());
        params.put("trade_status", "TRADE_SUCCESS");
        params.put("total_amount", trade.getTotalAmount().stripTrailingZeros().toPlainString());
        params.put("notify_id", UUID.randomUUID().toString().replace("-", ""));
        params.put("gmt_payment", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(trade.getPaidAt()));
        params.put("sign_type", "RSA2");
        params.put("sign", rsa2Signer.sign(params));
        return params;
    }

    /**
     * 构造一份签名后被恶意篡改金额的回调参数（用于验证 RSA2 验签拦截）。
     */
    public Map<String, String> buildTamperedNotifyParams(String outTradeNo) {
        MockTrade trade = trades.get(outTradeNo);
        if (trade == null) {
            throw new IllegalArgumentException("仿真交易不存在: " + outTradeNo);
        }
        Map<String, String> params = new LinkedHashMap<>();
        params.put("app_id", APP_ID);
        params.put("out_trade_no", trade.getOutTradeNo());
        params.put("trade_no", trade.getTradeNo());
        params.put("trade_status", "TRADE_SUCCESS");
        params.put("total_amount", trade.getTotalAmount().stripTrailingZeros().toPlainString());
        params.put("notify_id", UUID.randomUUID().toString().replace("-", ""));
        params.put("sign_type", "RSA2");
        params.put("sign", rsa2Signer.sign(params));
        // 故意篡改金额为 0.01 元，破坏 RSA2 签名完整性
        params.put("total_amount", "0.01");
        trade.setLastSimulateMode("TAMPERED_SIGN");
        return params;
    }

    public void clearAll() {
        trades.clear();
    }
}
