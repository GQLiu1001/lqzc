package com.lqzc.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lqzc.cache.bloom.BloomClient;
import com.lqzc.cache.bloom.BloomClientImpl;
import com.lqzc.common.constant.RedisConstant;
import com.lqzc.common.domain.CouponTemplate;
import com.lqzc.common.domain.InventoryItem;
import com.lqzc.common.domain.ShareLink;
import com.lqzc.common.enums.ShareBizType;
import com.lqzc.common.exception.LianqingException;
import com.lqzc.common.message.CouponReceiveMessage;
import com.lqzc.common.req.ShareCreateReq;
import com.lqzc.common.resp.ShareCreateResp;
import com.lqzc.common.resp.ShareResolveResp;
import com.lqzc.mapper.CouponTemplateMapper;
import com.lqzc.mapper.CustomerCouponMapper;
import com.lqzc.mapper.ShareLinkMapper;
import com.lqzc.service.impl.CouponTemplateServiceImpl;
import com.lqzc.service.impl.ShareLinkServiceImpl;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.redisson.api.RBloomFilter;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.Date;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringJUnitConfig(ShareLinkServiceIntegrationTest.Config.class)
class ShareLinkServiceIntegrationTest {

    @Configuration
    @EnableTransactionManagement
    static class Config {
        @Bean
        DataSource dataSource() {
            return new DriverManagerDataSource(
                    "jdbc:h2:mem:share-link-test;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000", "sa", "");
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource ds) {
            return new JdbcTemplate(ds);
        }

        @Bean
        PlatformTransactionManager transactionManager(DataSource ds) {
            return new DataSourceTransactionManager(ds);
        }

        @Bean
        SqlSessionFactory sqlSessionFactory(DataSource ds) throws Exception {
            MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(ds);
            MybatisConfiguration configuration = new MybatisConfiguration();
            configuration.setMapUnderscoreToCamelCase(true);
            factory.setConfiguration(configuration);
            return factory.getObject();
        }

        @Bean
        MapperFactoryBean<ShareLinkMapper> shareLinkMapper(SqlSessionFactory sf) {
            MapperFactoryBean<ShareLinkMapper> bean = new MapperFactoryBean<>(ShareLinkMapper.class);
            bean.setSqlSessionFactory(sf);
            return bean;
        }

        @Bean
        MapperFactoryBean<CouponTemplateMapper> couponTemplateMapper(SqlSessionFactory sf) {
            MapperFactoryBean<CouponTemplateMapper> bean = new MapperFactoryBean<>(CouponTemplateMapper.class);
            bean.setSqlSessionFactory(sf);
            return bean;
        }

        @Bean
        CustomerCouponMapper customerCouponMapper() {
            return mock(CustomerCouponMapper.class);
        }

        @Bean
        InventoryItemService inventoryItemService() {
            return mock(InventoryItemService.class);
        }

        @Bean
        CustomerCouponService customerCouponService() {
            return mock(CustomerCouponService.class);
        }

        @Bean
        CouponClaimService couponClaimService() {
            return mock(CouponClaimService.class);
        }

        @Bean
        CouponClaimRepository couponClaimRepository() {
            return mock(CouponClaimRepository.class);
        }

        @Bean
        StockAvailabilityRepository stockAvailabilityRepository() {
            return mock(StockAvailabilityRepository.class);
        }

        @Bean
        StringRedisTemplate stringRedisTemplate() {
            return mock(StringRedisTemplate.class);
        }

        @Bean
        RedissonClient redissonClient() {
            return mock(RedissonClient.class);
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        BloomClient bloomClient(RedissonClient redisson, StringRedisTemplate redis) {
            return new BloomClientImpl(redisson, redis);
        }

        @Bean
        CouponTemplateService couponTemplateService(CouponTemplateMapper templateMapper,
                                                    CustomerCouponMapper customerCouponMapper,
                                                    @Lazy ObjectProvider<ShareLinkService> shareLinkServiceProvider) {
            return new CouponTemplateServiceImpl(templateMapper, customerCouponMapper, shareLinkServiceProvider);
        }

        @Bean
        ShareLinkService shareLinkService(ShareLinkMapper shareLinkMapper,
                                          InventoryItemService inventoryItemService,
                                          CouponTemplateService couponTemplateService,
                                          CustomerCouponService customerCouponService,
                                          CouponClaimService couponClaimService,
                                          CouponClaimRepository couponClaimRepository,
                                          StockAvailabilityRepository stockAvailabilityRepository,
                                          BloomClient bloomClient,
                                          StringRedisTemplate stringRedisTemplate,
                                          RedissonClient redissonClient,
                                          ObjectMapper objectMapper) {
            return new ShareLinkServiceImpl(
                    shareLinkMapper,
                    inventoryItemService,
                    couponTemplateService,
                    customerCouponService,
                    couponClaimService,
                    couponClaimRepository,
                    stockAvailabilityRepository,
                    bloomClient,
                    stringRedisTemplate,
                    redissonClient,
                    objectMapper
            );
        }
    }

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ShareLinkService shareLinkService;
    @Autowired
    private ShareLinkMapper shareLinkMapper;
    @Autowired
    private CouponTemplateService couponTemplateService;
    @Autowired
    private CouponTemplateMapper couponTemplateMapper;
    @Autowired
    private InventoryItemService inventoryItemService;
    @Autowired
    private StockAvailabilityRepository stockAvailabilityRepository;
    @Autowired
    private CouponClaimService couponClaimService;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private RedissonClient redisson;

    private static final Map<String, Set<String>> bloomSets = new ConcurrentHashMap<>();
    private static final Map<String, String> redisKv = new ConcurrentHashMap<>();
    private static final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("""
                CREATE TABLE share_link (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    short_code VARCHAR(16) NOT NULL UNIQUE,
                    biz_type TINYINT NOT NULL,
                    target_id BIGINT NOT NULL,
                    creator_type TINYINT NOT NULL DEFAULT 1,
                    creator_id BIGINT DEFAULT NULL,
                    status TINYINT NOT NULL DEFAULT 1,
                    passcode VARCHAR(16) DEFAULT NULL,
                    expire_time TIMESTAMP DEFAULT NULL,
                    max_clicks INT DEFAULT NULL,
                    click_count BIGINT NOT NULL DEFAULT 0,
                    snapshot_title VARCHAR(150) DEFAULT NULL,
                    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
                """);
        jdbc.execute("""
                CREATE TABLE coupon_template (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    title VARCHAR(80) NOT NULL,
                    type TINYINT NOT NULL,
                    threshold_amount DECIMAL(10,2) DEFAULT 0.00,
                    discount_amount DECIMAL(10,2) DEFAULT 0.00,
                    discount_rate DECIMAL(4,2) DEFAULT 0.00,
                    max_discount DECIMAL(10,2) DEFAULT NULL,
                    valid_from TIMESTAMP NOT NULL,
                    valid_to TIMESTAMP NOT NULL,
                    total_issued INT DEFAULT 100,
                    per_user_limit INT DEFAULT 1,
                    status TINYINT DEFAULT 1,
                    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
                """);

        bloomSets.clear();
        redisKv.clear();
        locks.clear();
        reset(inventoryItemService, stockAvailabilityRepository, couponClaimService, redis, redisson);

        when(redisson.getBloomFilter(anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            RBloomFilter<String> filter = mock(RBloomFilter.class);
            when(filter.tryInit(anyLong(), anyDouble())).thenReturn(true);
            when(filter.add(anyString())).thenAnswer(a ->
                    bloomSets.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet()).add(a.getArgument(0)));
            when(filter.contains(anyString())).thenAnswer(a ->
                    bloomSets.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet()).contains(a.getArgument(0)));
            return filter;
        });

        when(redisson.getLock(anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            ReentrantLock reentrant = locks.computeIfAbsent(key, k -> new ReentrantLock());
            RLock lock = mock(RLock.class);
            when(lock.tryLock(anyLong(), anyLong(), any())).thenAnswer(a ->
                    reentrant.tryLock(a.getArgument(0), a.getArgument(2)));
            when(lock.isHeldByCurrentThread()).thenAnswer(a -> reentrant.isHeldByCurrentThread());
            doAnswer(a -> {
                reentrant.unlock();
                return null;
            }).when(lock).unlock();
            return lock;
        });

        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(redis.hasKey(anyString())).thenAnswer(inv -> redisKv.containsKey(inv.getArgument(0)));
        when(redis.delete(anyString())).thenAnswer(inv -> redisKv.remove(inv.getArgument(0)) != null);
        when(valueOps.get(anyString())).thenAnswer(inv -> redisKv.get(inv.getArgument(0)));
        doAnswer(inv -> {
            redisKv.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), anyString());
        doAnswer(inv -> {
            redisKv.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), anyString(), anyLong(), any());
        when(valueOps.setIfAbsent(anyString(), anyString(), anyLong(), any())).thenAnswer(inv ->
                redisKv.putIfAbsent(inv.getArgument(0), inv.getArgument(1)) == null);
        when(redis.execute(any(RedisScript.class), anyList(), any())).thenReturn(1L);
    }

    @Test
    void createAndResolveItemSharePopulatesBloomAndBlocksRandomCodeWithoutDbPenetration() {
        InventoryItem tile = new InventoryItem();
        tile.setId(10L);
        tile.setModel("Y12001");
        tile.setManufacturer("简一瓷砖");
        tile.setSpecification("1200x2400mm");
        tile.setSurface(6);
        tile.setCategory(2);
        tile.setSellingPrice(new BigDecimal("38.00"));
        tile.setUnitPerBox(1);
        tile.setTotalAmount(60);
        tile.setPicture("https://r2.example.com/slab.png");
        when(inventoryItemService.getById(10L)).thenReturn(tile);
        when(stockAvailabilityRepository.available(10L, false)).thenReturn(55);

        ShareCreateReq req = new ShareCreateReq();
        req.setBizType(ShareBizType.ITEM.getCode());
        req.setTargetId(10L);
        req.setExpireHours(24);
        ShareCreateResp created = shareLinkService.createShareLink(req, ShareLinkServiceImpl.CREATOR_CUSTOMER, 1001L);

        assertNotNull(created.getShortCode());
        assertTrue(bloomSets.get(RedisConstant.SHARE_SHORT_CODE_BLOOM).contains(created.getShortCode()));
        assertTrue(redisKv.containsKey(RedisConstant.SHARE_DETAIL_CACHE_PREFIX + created.getShortCode()));

        ShareResolveResp resolved = shareLinkService.resolveShareLink(created.getShortCode(), null);
        assertEquals("Y12001", resolved.getItemInfo().getModel());
        assertEquals(55, resolved.getItemInfo().getAvailableAmount());
        assertEquals(1L, resolved.getClickCount());

        // 随机不存在的短链直接被白名单布隆拦截，不应写入空值缓存也不应触达 DB
        assertThrows(LianqingException.class, () -> shareLinkService.resolveShareLink("NoSuch99", null));
        assertFalse(redisKv.containsKey(RedisConstant.SHARE_NULL_CACHE_PREFIX + "NoSuch99"));
    }

    @Test
    void whitelistBloomFalsePositiveCachesNotFoundMarkerToPreventDbPenetration() {
        // 触发一次正常创建完成预热后，手工向白名单布隆注入一个 DB 不存在的误判码
        InventoryItem tile = new InventoryItem();
        tile.setId(1L);
        tile.setModel("A8001");
        tile.setManufacturer("佛山陶瓷");
        tile.setSellingPrice(new BigDecimal("25.50"));
        tile.setTotalAmount(100);
        when(inventoryItemService.getById(1L)).thenReturn(tile);

        ShareCreateReq req = new ShareCreateReq();
        req.setBizType(ShareBizType.ITEM.getCode());
        req.setTargetId(1L);
        shareLinkService.createShareLink(req, 1, 1L);

        String falsePositiveCode = "FpCode88";
        bloomSets.computeIfAbsent(RedisConstant.SHARE_SHORT_CODE_BLOOM, k -> ConcurrentHashMap.newKeySet())
                .add(falsePositiveCode);

        // 第一次访问误判码：回源 DB 未命中，自动写入 share:null:FpCode88 = NOT_FOUND
        assertThrows(LianqingException.class, () -> shareLinkService.resolveShareLink(falsePositiveCode, null));
        assertEquals("NOT_FOUND", redisKv.get(RedisConstant.SHARE_NULL_CACHE_PREFIX + falsePositiveCode));

        // 即使此时旁路往 DB 插入同名记录，在短期负缓存有效期内请求依然被 Redis 直接拦截，证明不再穿透 DB
        ShareLink sneaky = new ShareLink();
        sneaky.setShortCode(falsePositiveCode);
        sneaky.setBizType(1);
        sneaky.setTargetId(1L);
        sneaky.setCreatorType(1);
        sneaky.setStatus(1);
        sneaky.setClickCount(0L);
        shareLinkMapper.insert(sneaky);

        assertThrows(LianqingException.class, () -> shareLinkService.resolveShareLink(falsePositiveCode, null));
    }

    @Test
    void couponShareCapsExpireAtValidToSupportsClaimAndCascadesInvalidationOnDisable() {
        Date now = new Date();
        Date couponEnd = new Date(now.getTime() + TimeUnit.HOURS.toMillis(6));
        CouponTemplate template = new CouponTemplate();
        template.setTitle("岩板专享满1000减120");
        template.setType(1);
        template.setThresholdAmount(new BigDecimal("1000.00"));
        template.setDiscountAmount(new BigDecimal("120.00"));
        template.setValidFrom(new Date(now.getTime() - 60_000L));
        template.setValidTo(couponEnd);
        template.setTotalIssued(200);
        template.setPerUserLimit(2);
        template.setStatus(1);
        couponTemplateMapper.insert(template);

        // 请求 72 小时短链，应自动截断对齐至优惠券 6 小时后的结束时间
        ShareCreateReq req = new ShareCreateReq();
        req.setBizType(ShareBizType.COUPON.getCode());
        req.setTargetId(template.getId());
        req.setExpireHours(72);
        req.setPasscode("VIP8");
        req.setMaxClicks(3);
        ShareCreateResp share = shareLinkService.createShareLink(req, ShareLinkServiceImpl.CREATOR_ADMIN, 99L);

        assertEquals(couponEnd.getTime() / 1000, share.getExpireTime().getTime() / 1000);

        // 口令错误应拒绝且不消耗 maxClicks
        assertThrows(LianqingException.class, () -> shareLinkService.resolveShareLink(share.getShortCode(), "WRONG"));

        // 通过分享短链一键领券
        CouponReceiveMessage claimMsg = new CouponReceiveMessage(888L, template.getId(), template.getTitle(), couponEnd);
        when(couponClaimService.accept(eq(888L), eq(template.getId()), eq(template.getTitle()), any(), eq(2)))
                .thenReturn(claimMsg);

        Map<String, String> claimResult = shareLinkService.claimCouponByShare(share.getShortCode(), "VIP8", 888L);
        assertEquals("PROCESSING", claimResult.get("status"));
        assertEquals(claimMsg.getMessageId(), claimResult.get("message_id"));

        // 后台下架该优惠券模板 -> 自动联动淘汰正向缓存并写入 REVOKED 负缓存与黑名单布隆
        couponTemplateService.changeTemplateStatus(template.getId(), 0);

        assertFalse(redisKv.containsKey(RedisConstant.SHARE_DETAIL_CACHE_PREFIX + share.getShortCode()));
        assertEquals("REVOKED", redisKv.get(RedisConstant.SHARE_NULL_CACHE_PREFIX + share.getShortCode()));
        assertTrue(bloomSets.get(RedisConstant.SHARE_SHORT_CODE_BLACKLIST_BLOOM).contains(share.getShortCode()));
        assertThrows(LianqingException.class, () -> shareLinkService.resolveShareLink(share.getShortCode(), "VIP8"));
    }
}
