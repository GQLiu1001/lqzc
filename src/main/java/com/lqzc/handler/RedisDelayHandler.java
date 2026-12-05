package com.lqzc.handler;

import com.lqzc.common.constant.DispatchConstant;
import com.lqzc.common.exception.LianqingException;
import com.lqzc.service.OrderInfoService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import org.redisson.api.RBlockingQueue;
import org.redisson.api.RedissonClient;
import org.springframework.context.annotation.Configuration;
import lombok.extern.slf4j.Slf4j;

@Configuration
@Slf4j
public class RedisDelayHandler {
    @Resource
    private RedissonClient redissonClient;

    @Resource
    private OrderInfoService orderInfoService;

    @PostConstruct
    public void listener() {
        Thread listenerThread = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {try {
                    RBlockingQueue<Long> blockingQueue = redissonClient.getBlockingQueue("queue_cancel");
                    Long orderId = blockingQueue.take();
                    orderInfoService.changeDispatchStatus(orderId, DispatchConstant.WAITING_DISPATCH);}
            catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (RuntimeException e) {
                    log.warn("Redis 派送延迟队列暂不可用", e);
                    try { Thread.sleep(1000); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                }}},"cancel-order-delay-listener");listenerThread.setDaemon(true);
                listenerThread.start();}}
