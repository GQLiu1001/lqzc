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
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** MySQL owns physical stock and durable pending orders; Redis is a rebuildable projection. */
@Service
@RequiredArgsConstructor
@Slf4j
public class StockReservationService {
    private static final DefaultRedisScript<Long> RESERVE_SCRIPT = new DefaultRedisScript<>("""
            local stock = tonumber(redis.call('get', KEYS[1]))
            local amount = tonumber(ARGV[1])
            if stock == nil then return -1 end
            if stock < amount then return 0 end
            redis.call('decrby', KEYS[1], amount)
            redis.call('set', KEYS[2], amount)
            return 1
            """, Long.class);

    private final StringRedisTemplate stringRedisTemplate;
    private final RedissonClient redissonClient;
    private final StockAvailabilityRepository availability;
    private final StockProjectionService projection;
    private final Object reservationResourceKey = new Object();

    /** The inventory row stays locked until order + detail + creation history commit together. */
    public void reserve(String orderNo, Long itemId, int amount, int databaseStock) {
        requireTransaction();
        if (amount <= 0) throw new LianqingException("商品数量必须大于0");
        Map<String, Integer> reservations = transactionReservations();
        String reservationId = orderNo + ":" + itemId;
        Integer held = reservations.get(reservationId);
        if (held != null) {
            if (held != amount) throw new LianqingException("同一订单的库存占位数量不一致");
            return;
        }

        int available = availability.available(itemId, true);
        if (available < amount) throw new LianqingException("商品库存不足");
        refreshAfterCompletion(itemId, orderNo);
        try {
            // Always rebuild before admitting a reservation, including after Redis
            // loss or offline sales made while Redis was unavailable.
            stringRedisTemplate.opsForValue().set(availableStockKey(itemId), String.valueOf(available));
            Long result = stringRedisTemplate.execute(RESERVE_SCRIPT,
                    List.of(availableStockKey(itemId), holdKey(orderNo, itemId)), String.valueOf(amount));
            if (result == null || result != 1L) throw new LianqingException("可售库存预占失败，请稍后重试");
        } catch (org.springframework.dao.DataAccessException e) {
            throw new LianqingException("线上库存服务暂不可用，请稍后再试");
        }
        reservations.put(reservationId, amount);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Integer> transactionReservations() {
        Map<String, Integer> held = (Map<String, Integer>)
                TransactionSynchronizationManager.getResource(reservationResourceKey);
        if (held != null) return held;
        Map<String, Integer> created = new HashMap<>();
        TransactionSynchronizationManager.bindResource(reservationResourceKey, created);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                TransactionSynchronizationManager.unbindResourceIfPossible(reservationResourceKey);
            }
        });
        return created;
    }

    /** Rebuild rather than increment: duplicate/late releases cannot inflate stock. */
    public void release(String orderNo, Long itemId) { rebuildQuietly(itemId, orderNo); }

    public void releaseAll(String orderNo, Collection<Long> itemIds) {
        itemIds.stream().distinct().sorted().forEach(itemId -> release(orderNo, itemId));
    }

    public void confirmAll(String orderNo, Collection<Long> itemIds) { releaseAll(orderNo, itemIds); }

    /** Protect existing mall reservations using MySQL even while Redis is unavailable. */
    public void reduceAvailableForCommittedSale(Long itemId, int amount, int databaseStock) {
        requireTransaction();
        if (amount <= 0) throw new LianqingException("库存扣减数量必须大于0");
        if (availability.available(itemId, true) < amount) {
            throw new LianqingException("商品库存不足或已被待支付订单占用");
        }
        // Redis failure must not roll back the sale. Refresh only after completion.
        refreshAfterCompletion(itemId, null);
    }

    public void increaseAvailableAfterCommit(Long itemId, int amount, int databaseStockBeforeChange) {
        if (amount > 0) refreshAfterCompletion(itemId, null);
    }

    public int getAvailableStock(Long itemId, int databaseStock) {
        // Do not spend a Redis timeout on every displayed product during an outage.
        // Physical stock alone would forget unpaid reservations, so read the durable view.
        return availability.available(itemId, false);
    }

    /** Rankings are optional and cannot undo a committed transaction. */
    public void recordSaleAfterCommit(String model, int amount) {
        Runnable update = () -> {
            try {
                stringRedisTemplate.opsForZSet().incrementScore(RedisConstant.HOT_SALES, model, amount);
            } catch (RuntimeException e) {
                log.warn("成交已提交，暂无法更新热销榜: model={}", model);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() { update.run(); }
            });
        } else update.run();
    }

    private void refreshAfterCompletion(Long itemId, String orderNo) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) { rebuildQuietly(itemId, orderNo); }
            });
        } else rebuildQuietly(itemId, orderNo);
    }

    private void rebuildQuietly(Long itemId, String orderNo) {
        try {
            projection.rebuild(itemId, orderNo);
        } catch (RuntimeException e) {
            // Admission always rebuilds under the same MySQL row lock, including
            // across app instances, so stale cache values cannot admit extra orders.
            log.warn("可售库存投影暂未更新，下次线上预占前重建: itemId={}", itemId);
        }
    }

    private void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("库存预占或扣减必须在数据库事务中执行");
        }
    }

    public void scheduleExpiration(String orderNo, Collection<Long> itemIds) {
        try {
            String message = orderNo + "|" + itemIds.stream().map(String::valueOf).collect(Collectors.joining(","));
            RBlockingQueue<String> queue = redissonClient.getBlockingQueue(RedisConstant.MALL_STOCK_EXPIRE_QUEUE);
            RDelayedQueue<String> delayed = redissonClient.getDelayedQueue(queue);
            delayed.offer(message, RedisConstant.MALL_STOCK_HOLD_MINUTES, TimeUnit.MINUTES);
        } catch (RuntimeException e) {
            log.warn("暂无法投递订单超时消息，由数据库定时扫描兜底: orderNo={}", orderNo);
        }
    }

    public ExpirationMessage parseExpirationMessage(String message) {
        String[] parts = message.split("\\|", 2);
        if (parts.length != 2 || parts[0].isBlank()) throw new IllegalArgumentException("非法库存占位到期消息");
        List<Long> ids = parts[1].isBlank() ? List.of()
                : List.of(parts[1].split(",")).stream().map(Long::valueOf).toList();
        return new ExpirationMessage(parts[0], ids);
    }

    private String availableStockKey(Long itemId) {
        return RedisConstant.MALL_AVAILABLE_STOCK_PREFIX + "{" + itemId + "}";
    }

    private String holdKey(String orderNo, Long itemId) {
        return RedisConstant.MALL_STOCK_HOLD_PREFIX + "{" + itemId + "}:" + orderNo;
    }

    public record ExpirationMessage(String orderNo, List<Long> itemIds) { }
}
