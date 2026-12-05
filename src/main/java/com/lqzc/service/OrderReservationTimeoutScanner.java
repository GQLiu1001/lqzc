package com.lqzc.service;

import com.lqzc.common.constant.RedisConstant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.stream.Collectors;

/** Durable expiry fallback when Redis is down or a delayed message was lost. */
@Component
@RequiredArgsConstructor
@Slf4j
public class OrderReservationTimeoutScanner {
    private final StockAvailabilityRepository availability;
    private final OrderReservationTimeoutService timeoutService;

    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    public void expirePendingOrders() {
        Date before = new Date(System.currentTimeMillis()
                - RedisConstant.MALL_STOCK_HOLD_MINUTES * 60_000L);
        for (String orderNo : availability.expiredOrderNumbers(before, 100)) {
            try {
                String ids = availability.orderItemIds(orderNo).stream()
                        .map(String::valueOf).collect(Collectors.joining(","));
                timeoutService.expire(orderNo + "|" + ids);
            } catch (RuntimeException e) {
                log.warn("订单超时关闭失败，下轮扫描重试: orderNo={}", orderNo, e);
            }
        }
    }
}
