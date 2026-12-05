package com.lqzc.service;

import com.lqzc.common.exception.LianqingException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real JDBC transactions/row locks with Redis connection failures injected at the boundary. */
@SpringJUnitConfig(StockOutageIntegrationTest.Config.class)
class StockOutageIntegrationTest {
    @Configuration
    @EnableTransactionManagement
    static class Config {
        @Bean DataSource dataSource() {
            return new DriverManagerDataSource("jdbc:h2:mem:stock-outage;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000", "sa", "");
        }
        @Bean JdbcTemplate jdbc(DataSource ds) { return new JdbcTemplate(ds); }
        @Bean PlatformTransactionManager tx(DataSource ds) { return new DataSourceTransactionManager(ds); }
        @Bean StringRedisTemplate redis() { return mock(StringRedisTemplate.class); }
        @Bean RedissonClient redisson() { return mock(RedissonClient.class); }
        @Bean StockAvailabilityRepository availability(JdbcTemplate jdbc) { return new StockAvailabilityRepository(jdbc); }
        @Bean StockProjectionService projection(StockAvailabilityRepository a, StringRedisTemplate r) {
            return new StockProjectionService(a, r);
        }
        @Bean StockReservationService stock(StringRedisTemplate r, RedissonClient c,
                                           StockAvailabilityRepository a, StockProjectionService p) {
            return new StockReservationService(r, c, a, p);
        }
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager manager;
    @Autowired StockReservationService stock;
    @Autowired StockAvailabilityRepository availability;
    @Autowired StringRedisTemplate redis;
    private TransactionTemplate tx;
    private final AtomicBoolean down = new AtomicBoolean();
    private final Map<String, String> cache = new ConcurrentHashMap<>();
    private static final String KEY = "mall:stock:available:{7}";

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup() {
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE inventory_item(id BIGINT PRIMARY KEY,total_amount INT,version INT DEFAULT 0)");
        jdbc.execute("CREATE TABLE order_info(id BIGINT AUTO_INCREMENT PRIMARY KEY,order_no VARCHAR(50),order_source INT,order_status INT,pay_status INT,create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE order_detail(order_id BIGINT,item_id BIGINT,amount INT)");
        jdbc.execute("CREATE TABLE order_status_history(order_id BIGINT,from_status INT,to_status INT,remark VARCHAR(100))");
        jdbc.update("INSERT INTO inventory_item(id,total_amount) VALUES(7,20)");
        tx = new TransactionTemplate(manager);
        reset(redis);
        down.set(false);
        cache.clear();
        ValueOperations<String, String> values = mock(ValueOperations.class);
        ZSetOperations<String, String> ranks = mock(ZSetOperations.class);
        when(redis.opsForValue()).thenAnswer(i -> { checkRedis(); return values; });
        when(redis.opsForZSet()).thenAnswer(i -> { checkRedis(); return ranks; });
        doAnswer(i -> { cache.put(i.getArgument(0), i.getArgument(1)); return null; })
                .when(values).set(anyString(), anyString());
        when(values.get(anyString())).thenAnswer(i -> cache.get(i.getArgument(0)));
        when(redis.delete(anyString())).thenAnswer(i -> { checkRedis(); return cache.remove(i.getArgument(0)) != null; });
        doAnswer(i -> {
            checkRedis();
            List<String> keys = i.getArgument(1);
            Object[] args = (Object[]) i.getRawArguments()[2];
            int amount = Integer.parseInt(args[0].toString());
            int available = Integer.parseInt(cache.get(keys.getFirst()));
            if (available < amount) return 0L;
            cache.put(keys.getFirst(), String.valueOf(available - amount));
            cache.put(keys.get(1), String.valueOf(amount));
            return 1L;
        }).when(redis).execute(any(RedisScript.class), anyList(), any(Object[].class));
    }

    private void checkRedis() {
        if (down.get()) throw new RedisConnectionFailureException("injected outage");
    }

    private void pending(String no, int amount) {
        jdbc.update("INSERT INTO order_info(order_no,order_source,order_status,pay_status) VALUES(?,1,0,0)", no);
        Long id = jdbc.queryForObject("SELECT id FROM order_info WHERE order_no=?", Long.class, no);
        jdbc.update("INSERT INTO order_detail VALUES(?,7,?)", id, amount);
        jdbc.update("INSERT INTO order_status_history VALUES(?,NULL,0,'用户下单')", id);
    }

    private void counterSale(int amount) {
        tx.executeWithoutResult(s -> {
            stock.reduceAvailableForCommittedSale(7L, amount, 999);
            jdbc.update("UPDATE inventory_item SET total_amount=total_amount-?,version=version+1 WHERE id=7", amount);
            stock.recordSaleAfterCommit("tile", amount);
        });
    }

    private int physical() { return jdbc.queryForObject("SELECT total_amount FROM inventory_item WHERE id=7", Integer.class); }

    @Test
    void counterSaleCommitsDuringOutageAndReadFallbackSubtractsPendingOrders() {
        pending("held", 8);
        down.set(true);
        counterSale(5);
        assertEquals(15, physical());
        assertEquals(7, stock.getAvailableStock(7L, 15));
    }

    @Test
    void counterSaleCannotConsumeExistingMallReservationsDuringOutage() {
        pending("held", 18);
        down.set(true);
        assertThrows(LianqingException.class, () -> counterSale(3));
        assertEquals(20, physical());
    }

    @Test
    void onlineAdmissionFailsClosedDuringOutage() {
        down.set(true);
        LianqingException failure = assertThrows(LianqingException.class,
                () -> tx.executeWithoutResult(s -> stock.reserve("new", 7L, 2, 20)));
        assertTrue(failure.getMessage().contains("暂不可用"));
        assertEquals(20, physical());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM order_info", Integer.class));
    }

    @Test
    void recoveryRebuildsStaleCacheBeforeNewReservationAndKeepsExistingHolds() {
        pending("held", 8);
        cache.put(KEY, "999");
        down.set(true);
        counterSale(5);
        down.set(false);
        assertEquals(7, stock.getAvailableStock(7L, 15));
        tx.executeWithoutResult(s -> {
            stock.reserve("new", 7L, 2, 999);
            pending("new", 2);
        });
        assertEquals(15, physical());
        assertEquals("5", cache.get(KEY));
    }

    @Test
    void rollbackAndRepeatedCancellationRebuildWithoutInflatingStock() {
        pending("held", 8);
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(s -> {
            stock.reduceAvailableForCommittedSale(7L, 5, 20);
            jdbc.update("UPDATE inventory_item SET total_amount=15 WHERE id=7");
            throw new IllegalStateException("business failure");
        }));
        assertEquals(20, physical());
        assertEquals("12", cache.get(KEY));
        jdbc.update("UPDATE order_info SET order_status=4 WHERE order_no='held'");
        stock.release("held", 7L);
        stock.release("held", 7L);
        assertEquals("20", cache.get(KEY));
    }

    @Test
    void legacyCounterOrdersAreNotCountedAsMallReservations() {
        jdbc.update("INSERT INTO order_info(order_no,order_source,order_status,pay_status) VALUES('counter',1,0,0)");
        jdbc.update("INSERT INTO order_detail SELECT id,7,18 FROM order_info WHERE order_no='counter'");
        assertEquals(20, availability.available(7L, false));
    }

    @Test
    void sameTransactionReservationRetryDoesNotDeductTwice() {
        tx.executeWithoutResult(s -> {
            stock.reserve("same", 7L, 3, 20);
            stock.reserve("same", 7L, 3, 20);
            assertEquals("17", cache.get(KEY));
            pending("same", 3);
        });
        assertEquals("17", cache.get(KEY));
    }

    @Test
    void concurrentCounterSaleWaitsForOnlineOrderCommitAndThenSeesItsReservation() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch reserved = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        try {
            Future<?> online = pool.submit(() -> tx.executeWithoutResult(s -> {
                stock.reserve("racing", 7L, 18, 20);
                reserved.countDown();
                try { assertTrue(commit.await(4, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { throw new IllegalStateException(e); }
                pending("racing", 18);
            }));
            assertTrue(reserved.await(4, TimeUnit.SECONDS));
            Future<?> offline = pool.submit(() -> counterSale(3));
            assertThrows(TimeoutException.class, () -> offline.get(150, TimeUnit.MILLISECONDS));
            commit.countDown();
            online.get(4, TimeUnit.SECONDS);
            ExecutionException failure = assertThrows(ExecutionException.class, () -> offline.get(4, TimeUnit.SECONDS));
            assertInstanceOf(LianqingException.class, failure.getCause());
            assertEquals(20, physical());
            assertEquals("2", cache.get(KEY));
        } finally {
            commit.countDown();
            pool.shutdownNow();
        }
    }
}
