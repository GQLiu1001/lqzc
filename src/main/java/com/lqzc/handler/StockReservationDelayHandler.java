package com.lqzc.handler;

import com.lqzc.common.constant.RedisConstant;
import com.lqzc.service.OrderReservationTimeoutService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RBlockingQueue;
import org.redisson.api.RedissonClient;
import org.springframework.context.annotation.Configuration;

/** 监听待支付订单的库存占位到期消息。 */
@Configuration
@RequiredArgsConstructor
@Slf4j
public class StockReservationDelayHandler {

    private final RedissonClient redissonClient;
    private final OrderReservationTimeoutService timeoutService;

    @PostConstruct
    public void listen() {
        Thread listenerThread = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    RBlockingQueue<String> blockingQueue =
                            redissonClient.getBlockingQueue(RedisConstant.MALL_STOCK_EXPIRE_QUEUE);
                    timeoutService.expire(blockingQueue.take());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (Exception e) {
                    log.error("处理库存占位到期消息失败", e);
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }, "mall-stock-reservation-expire-listener");
        listenerThread.setDaemon(true);
        listenerThread.start();
    }
}
