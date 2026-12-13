package com.lqzc.pay;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 统一支付网关策略接口（1:1 对齐支付宝电脑网站支付核心协议）。
 * 默认使用本地仿真实现 {@link MockAlipayGateway}，后续可无缝切换真实支付宝沙箱/生产实现。
 */
public interface PaymentGateway {

    String providerName();

    CreateTradeResult createTrade(String outTradeNo, BigDecimal totalAmount, String subject);

    boolean verifyNotify(Map<String, String> params);

    TradeQueryResult queryTrade(String outTradeNo);

    CloseTradeResult closeTrade(String outTradeNo);

    RefundTradeResult refundTrade(String outTradeNo, BigDecimal refundAmount, String reason);

    enum TradeStatus {
        NOT_FOUND,
        WAIT_BUYER_PAY,
        TRADE_SUCCESS,
        TRADE_CLOSED,
        TRADE_REFUNDED
    }

    record CreateTradeResult(
            String outTradeNo,
            String tradeNo,
            BigDecimal totalAmount,
            String cashierUrl,
            String provider
    ) {}

    record TradeQueryResult(
            String outTradeNo,
            String tradeNo,
            TradeStatus status,
            BigDecimal totalAmount
    ) {}

    record CloseTradeResult(
            boolean closed,
            boolean alreadyPaid,
            String tradeNo,
            String message
    ) {}

    record RefundTradeResult(
            boolean refunded,
            String refundNo,
            BigDecimal refundAmount,
            String message
    ) {}
}
