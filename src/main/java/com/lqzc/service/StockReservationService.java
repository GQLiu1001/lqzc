package com.lqzc.service;

import com.lqzc.common.constant.RedisConstant;
import com.lqzc.common.exception.LianqingException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RBlockingQueue;
import org.redisson.api.RDelayedQueue;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 商城库存预占服务。
 *
 * <p>MySQL 的 total_amount 是实际库存，Redis 的 available key 是扣除待支付占位后的
 * 可售库存。下单只操作 Redis 可售库存；支付成功后再使用 MySQL 乐观锁扣减实际库存。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class StockReservationService {

    private static final DefaultRedisScript<Long> RESERVE_SCRIPT = new DefaultRedisScript<>("""
            local amount = tonumber(ARGV[1])
            local held = tonumber(redis.call('get', KEYS[2]))
            if held ~= nil then
                if held == amount then
                    return 2
                end
                return -2
            end
            local stock = tonumber(redis.call('get', KEYS[1]))
            if stock == nil then
                return -1
            end
            if stock < amount then
                return 0
            end
            redis.call('decrby', KEYS[1], amount)
            redis.call('set', KEYS[2], amount)
            return 1
            """, Long.class);

    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>("""
            local amount = tonumber(redis.call('get', KEYS[2]))
            if amount == nil then
                return 0
            end
            redis.call('incrby', KEYS[1], amount)
            redis.call('del', KEYS[2])
            return amount
            """, Long.class);

    private static final DefaultRedisScript<Long> CONFIRM_SCRIPT = new DefaultRedisScript<>("""
            return redis.call('del', KEYS[1])
            """, Long.class);

    private final StringRedisTemplate stringRedisTemplate;
    private final RedissonClient redissonClient;

    /**
     * 原子预占单个商品的共享可售库存。
     */
    public void reserve(String orderNo, Long itemId, int amount, int databaseStock) {
        if (amount <= 0) {
            throw new LianqingException("商品数量必须大于0");
        }

        String availableKey = availableStockKey(itemId);
        String holdKey = holdKey(orderNo, itemId);

        // 首次访问时以 MySQL 实际库存初始化。SETNX 保证并发下只有一个请求初始化成功。
        stringRedisTemplate.opsForValue().setIfAbsent(availableKey, String.valueOf(databaseStock));
        Long result = stringRedisTemplate.execute(
                RESERVE_SCRIPT,
                List.of(availableKey, holdKey),
                String.valueOf(amount)
        );

        if (result == null || result == -1L) {
            throw new LianqingException("可售库存尚未初始化，请稍后重试");
        }
        if (result == -2L) {
            throw new LianqingException("同一订单的库存占位数量不一致");
        }
        if (result == 0L) {
            throw new LianqingException("商品库存不足");
        }
        // result=2 表示同一订单的重复请求，直接按幂等成功处理。
        log.debug("库存预占成功: orderNo={}, itemId={}, amount={}, idempotent={}",
                orderNo, itemId, amount, result == 2L);
    }

    /**
     * 取消或超时后原子归还可售库存。hold key 的删除让重复释放天然幂等。
     */
    public void release(String orderNo, Long itemId) {
        Long released = stringRedisTemplate.execute(
                RELEASE_SCRIPT,
                List.of(availableStockKey(itemId), holdKey(orderNo, itemId))
        );
        if (released != null && released > 0) {
            log.info("库存占位已释放: orderNo={}, itemId={}, amount={}", orderNo, itemId, released);
        }
    }

    public void releaseAll(String orderNo, Collection<Long> itemIds) {
        itemIds.forEach(itemId -> release(orderNo, itemId));
    }

    /**
     * 支付成功后只确认并删除占位，不能把共享可售库存加回去。
     */
    public void confirmAll(String orderNo, Collection<Long> itemIds) {
        itemIds.forEach(itemId -> stringRedisTemplate.execute(
                CONFIRM_SCRIPT,
                List.of(holdKey(orderNo, itemId))
        ));
    }

    /**
     * 延迟消息包含订单号和商品 ID。即使数据库事务未提交便宕机，消费者也能释放孤儿占位。
     */
    public void scheduleExpiration(String orderNo, Collection<Long> itemIds) {
        String message = orderNo + "|" + itemIds.stream()
                .map(String::valueOf)
                .collect(Collectors.joining(","));
        RBlockingQueue<String> blockingQueue = redissonClient.getBlockingQueue(RedisConstant.MALL_STOCK_EXPIRE_QUEUE);
        RDelayedQueue<String> delayedQueue = redissonClient.getDelayedQueue(blockingQueue);
        delayedQueue.offer(message, RedisConstant.MALL_STOCK_HOLD_MINUTES, TimeUnit.MINUTES);
    }

    public ExpirationMessage parseExpirationMessage(String message) {
        String[] parts = message.split("\\|", 2);
        if (parts.length != 2 || parts[0].isBlank()) {
            throw new IllegalArgumentException("非法库存占位到期消息: " + message);
        }
        List<Long> itemIds = parts[1].isBlank()
                ? List.of()
                : List.of(parts[1].split(",")).stream().map(Long::valueOf).toList();
        return new ExpirationMessage(parts[0], itemIds);
    }

    private String availableStockKey(Long itemId) {
        return RedisConstant.MALL_AVAILABLE_STOCK_PREFIX + "{" + itemId + "}";
    }

    private String holdKey(String orderNo, Long itemId) {
        return RedisConstant.MALL_STOCK_HOLD_PREFIX + "{" + itemId + "}:" + orderNo;
    }

    public record ExpirationMessage(String orderNo, List<Long> itemIds) {
    }
}
