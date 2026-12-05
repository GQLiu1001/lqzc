package com.lqzc.cache.bloom;

import com.lqzc.common.constant.RedisConstant;
import com.lqzc.common.exception.LianqingException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RBloomFilter;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

@Slf4j
@Component
@RequiredArgsConstructor
public class BloomClientImpl implements BloomClient {

    public static final long EXPECTED_INSERTIONS = 1_000_000L;
    public static final double FALSE_PROBABILITY = 0.001D;
    private static final int MAX_RETRY_TIMES = 3;
    private static final long NOT_FOUND_TTL_MINUTES = 2L;

    private final RedissonClient redissonClient;
    private final StringRedisTemplate stringRedisTemplate;

    private final Map<String, RBloomFilter<String>> bloomFilterCache = new ConcurrentHashMap<>();

    private RBloomFilter<String> getOrInitFilter(String bloomKey) {
        return bloomFilterCache.computeIfAbsent(bloomKey, key -> {
            RBloomFilter<String> filter = redissonClient.getBloomFilter(key);
            filter.tryInit(EXPECTED_INSERTIONS, FALSE_PROBABILITY);
            return filter;
        });
    }

    @Override
    public boolean add(String bloomKey, String value) {
        boolean added = getOrInitFilter(bloomKey).add(value);
        // 元素真实写入后，主动清理此前可能残留的误判空值标记
        stringRedisTemplate.delete(notFoundKey(bloomKey, value));
        return added;
    }

    @Override
    public boolean fastContains(String bloomKey, String value) {
        return getOrInitFilter(bloomKey).contains(value);
    }

    @Override
    public boolean mightContain(String bloomKey, String value, Function<String, Boolean> verifyFunction) {
        return mightContainWithRetry(bloomKey, value, verifyFunction, 0);
    }

    private boolean mightContainWithRetry(String bloomKey,
                                          String value,
                                          Function<String, Boolean> verifyFunction,
                                          int retryCount) {
        if (!getOrInitFilter(bloomKey).contains(value)) {
            return false;
        }

        String nfKey = notFoundKey(bloomKey, value);
        if (Boolean.TRUE.equals(stringRedisTemplate.hasKey(nfKey))) {
            return false;
        }

        String lockKey = "bloom:lock:" + bloomKey + ":" + value;
        RLock lock = redissonClient.getLock(lockKey);
        boolean locked = false;
        try {
            locked = lock.tryLock(100, 5000, TimeUnit.MILLISECONDS);
            if (locked) {
                if (Boolean.TRUE.equals(stringRedisTemplate.hasKey(nfKey))) {
                    return false;
                }
                boolean dbExists = Boolean.TRUE.equals(verifyFunction.apply(value));
                if (!dbExists) {
                    stringRedisTemplate.opsForValue().set(nfKey, "0", NOT_FOUND_TTL_MINUTES, TimeUnit.MINUTES);
                }
                return dbExists;
            }
            if (retryCount >= MAX_RETRY_TIMES) {
                log.warn("布隆过滤器回源校验获取锁超过最大重试次数: bloomKey={}, value={}", bloomKey, value);
                return false;
            }
            Thread.sleep(80L);
            return mightContainWithRetry(bloomKey, value, verifyFunction, retryCount + 1);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LianqingException("布隆过滤器校验被中断，请稍后重试");
        } finally {
            if (locked && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    private static String notFoundKey(String bloomKey, String value) {
        return RedisConstant.BLOOM_NOT_FOUND_PREFIX + bloomKey + ":" + value;
    }
}
