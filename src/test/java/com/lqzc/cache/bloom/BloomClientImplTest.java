package com.lqzc.cache.bloom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RBloomFilter;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BloomClientImplTest {

    private static final String BLOOM_KEY = "share:bloom:active";

    private RedissonClient redissonClient;
    private StringRedisTemplate redisTemplate;
    private Set<String> bloomBits;
    private Map<String, String> kvStore;
    private Map<String, ReentrantLock> lockMap;
    private BloomClientImpl bloomClient;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redissonClient = mock(RedissonClient.class);
        redisTemplate = mock(StringRedisTemplate.class);
        bloomBits = ConcurrentHashMap.newKeySet();
        kvStore = new ConcurrentHashMap<>();
        lockMap = new ConcurrentHashMap<>();

        RBloomFilter<String> filter = mock(RBloomFilter.class);
        doReturn(filter).when(redissonClient).getBloomFilter(anyString());
        when(filter.tryInit(anyLong(), anyDouble())).thenReturn(true);
        when(filter.add(anyString())).thenAnswer(inv -> bloomBits.add(inv.getArgument(0)));
        when(filter.contains(anyString())).thenAnswer(inv -> bloomBits.contains(inv.getArgument(0)));

        when(redissonClient.getLock(anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            ReentrantLock reentrantLock = lockMap.computeIfAbsent(key, k -> new ReentrantLock());
            RLock rLock = mock(RLock.class);
            when(rLock.tryLock(anyLong(), anyLong(), any())).thenAnswer(lockInv -> {
                long wait = lockInv.getArgument(0);
                TimeUnit unit = lockInv.getArgument(2);
                return reentrantLock.tryLock(wait, unit);
            });
            when(rLock.isHeldByCurrentThread()).thenAnswer(i -> reentrantLock.isHeldByCurrentThread());
            doAnswer(i -> {
                reentrantLock.unlock();
                return null;
            }).when(rLock).unlock();
            return rLock;
        });

        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(redisTemplate.hasKey(anyString())).thenAnswer(inv -> kvStore.containsKey(inv.getArgument(0)));
        when(redisTemplate.delete(anyString())).thenAnswer(inv -> kvStore.remove(inv.getArgument(0)) != null);
        doAnswer(inv -> {
            kvStore.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), anyString(), anyLong(), any());

        bloomClient = new BloomClientImpl(redissonClient, redisTemplate);
    }

    @Test
    void fastContainsAndMightContainRejectAbsentValueWithoutDbCall() {
        AtomicInteger dbQueries = new AtomicInteger();

        assertFalse(bloomClient.fastContains(BLOOM_KEY, "AbCd1234"));
        assertFalse(bloomClient.mightContain(BLOOM_KEY, "AbCd1234", code -> {
            dbQueries.incrementAndGet();
            return true;
        }));
        assertEquals(0, dbQueries.get(), "布隆过滤器判定不存在时绝不应触发数据库回源");
    }

    @Test
    void falsePositiveWritesNegativeMarkerAndBlocksSubsequentPenetration() {
        // 模拟布隆过滤器误判：位图返回存在，但数据库实际不存在
        bloomBits.add("FalsePos");
        AtomicInteger dbQueries = new AtomicInteger();

        assertFalse(bloomClient.mightContain(BLOOM_KEY, "FalsePos", code -> {
            dbQueries.incrementAndGet();
            return false;
        }));
        // 连续多次再次请求同一误判短链码，应直接命中 bloom:not-found 空值缓存
        for (int i = 0; i < 5; i++) {
            assertFalse(bloomClient.mightContain(BLOOM_KEY, "FalsePos", code -> {
                dbQueries.incrementAndGet();
                return false;
            }));
        }
        assertEquals(1, dbQueries.get(), "布隆误判后应由短期空值标记拦截，数据库只应被访问 1 次");

        // 当该短链码后续被真实创建写入布隆过滤器时，应清理残留空值标记
        bloomClient.add(BLOOM_KEY, "FalsePos");
        assertTrue(bloomClient.mightContain(BLOOM_KEY, "FalsePos", code -> {
            dbQueries.incrementAndGet();
            return true;
        }));
        assertEquals(2, dbQueries.get());
    }

    @Test
    void concurrentFalsePositiveBurstQueriesDatabaseOnlyOnce() throws Exception {
        bloomBits.add("HotMiss1");
        AtomicInteger dbQueries = new AtomicInteger();
        int threads = 8;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);

        try {
            var futures = new java.util.ArrayList<Future<Boolean>>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(3, TimeUnit.SECONDS);
                    return bloomClient.mightContain(BLOOM_KEY, "HotMiss1", code -> {
                        dbQueries.incrementAndGet();
                        try {
                            Thread.sleep(30L);
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
                        }
                        return false;
                    });
                }));
            }
            assertTrue(ready.await(3, TimeUnit.SECONDS));
            start.countDown();
            for (Future<Boolean> future : futures) {
                assertFalse(future.get(5, TimeUnit.SECONDS));
            }
            assertEquals(1, dbQueries.get(), "高并发误判流量在 Single-Flight 锁下只能回源 DB 一次");
        } finally {
            pool.shutdownNow();
        }
    }
}
