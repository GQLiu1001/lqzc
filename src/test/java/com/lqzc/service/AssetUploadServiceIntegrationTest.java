package com.lqzc.service;

import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.model.*;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lqzc.center.R2StorageCenter;
import com.lqzc.common.domain.InventoryItem;
import com.lqzc.common.exception.LianqingException;
import com.lqzc.common.req.ChunkUploadInitReq;
import com.lqzc.common.resp.AssetUploadResp;
import com.lqzc.common.resp.ChunkUploadInitResp;
import com.lqzc.common.resp.ChunkUploadUrlResp;
import com.lqzc.mapper.MaterialAssetMapper;
import com.lqzc.mapper.StorageObjectMapper;
import com.lqzc.service.impl.AssetUploadServiceImpl;
import com.lqzc.utils.HashUtils;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringJUnitConfig(AssetUploadServiceIntegrationTest.Config.class)
class AssetUploadServiceIntegrationTest {

    @Configuration
    @EnableTransactionManagement
    static class Config {
        @Bean
        DataSource dataSource() {
            return new DriverManagerDataSource(
                    "jdbc:h2:mem:asset-upload-test;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000", "sa", "");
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
        MapperFactoryBean<StorageObjectMapper> storageObjectMapper(SqlSessionFactory sf) {
            MapperFactoryBean<StorageObjectMapper> bean = new MapperFactoryBean<>(StorageObjectMapper.class);
            bean.setSqlSessionFactory(sf);
            return bean;
        }

        @Bean
        MapperFactoryBean<MaterialAssetMapper> materialAssetMapper(SqlSessionFactory sf) {
            MapperFactoryBean<MaterialAssetMapper> bean = new MapperFactoryBean<>(MaterialAssetMapper.class);
            bean.setSqlSessionFactory(sf);
            return bean;
        }

        @Bean
        InventoryItemService inventoryItemService() {
            return mock(InventoryItemService.class);
        }

        @Bean
        AmazonS3 amazonS3() {
            return mock(AmazonS3.class);
        }

        @Bean
        R2StorageCenter r2StorageCenter(AmazonS3 s3) {
            return new R2StorageCenter(s3, "lqzc-assets", "https://cdn.lqzc.example.com");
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
        MultipartUploadSessionStore multipartUploadSessionStore(StringRedisTemplate redis, ObjectMapper mapper) {
            return new MultipartUploadSessionStore(redis, mapper);
        }

        @Bean
        AssetUploadService assetUploadService(StorageObjectMapper storageObjectMapper,
                                              MaterialAssetMapper materialAssetMapper,
                                              InventoryItemService inventoryItemService,
                                              MultipartUploadSessionStore sessionStore,
                                              R2StorageCenter r2StorageCenter,
                                              RedissonClient redissonClient,
                                              PlatformTransactionManager txManager) {
            return new AssetUploadServiceImpl(
                    storageObjectMapper,
                    materialAssetMapper,
                    inventoryItemService,
                    sessionStore,
                    r2StorageCenter,
                    redissonClient,
                    txManager
            );
        }
    }

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AssetUploadService assetUploadService;
    @Autowired
    private InventoryItemService inventoryItemService;
    @Autowired
    private AmazonS3 s3;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private RedissonClient redisson;

    private final Map<String, byte[]> r2Objects = new ConcurrentHashMap<>();
    private final Map<String, NavigableMap<Integer, byte[]>> multipartBuffers = new ConcurrentHashMap<>();
    private final Set<String> abortedUploadIds = ConcurrentHashMap.newKeySet();
    private final AtomicInteger putObjectCalls = new AtomicInteger();
    private final Map<String, String> redisKv = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Double>> redisZSets = new ConcurrentHashMap<>();
    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final Map<Long, InventoryItem> items = new ConcurrentHashMap<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("""
                CREATE TABLE storage_object (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    file_hash CHAR(64) NOT NULL UNIQUE,
                    file_size BIGINT NOT NULL,
                    mime_type VARCHAR(100) NOT NULL,
                    object_key VARCHAR(255) NOT NULL,
                    public_url VARCHAR(500) NOT NULL,
                    reference_count INT NOT NULL DEFAULT 1,
                    status TINYINT NOT NULL DEFAULT 1,
                    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
                """);
        jdbc.execute("""
                CREATE TABLE material_asset (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    item_id BIGINT DEFAULT NULL,
                    storage_id BIGINT NOT NULL,
                    original_name VARCHAR(255) NOT NULL,
                    file_extension VARCHAR(20) NOT NULL,
                    asset_type TINYINT NOT NULL DEFAULT 1,
                    uploader_id BIGINT DEFAULT NULL,
                    fast_upload TINYINT NOT NULL DEFAULT 0,
                    status TINYINT NOT NULL DEFAULT 1,
                    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
                """);

        r2Objects.clear();
        multipartBuffers.clear();
        abortedUploadIds.clear();
        putObjectCalls.set(0);
        redisKv.clear();
        redisZSets.clear();
        locks.clear();
        items.clear();
        reset(inventoryItemService, s3, redis, redisson);

        registerItem(1L, "Y12001-WH1");
        registerItem(2L, "Y12001-WH2");
        when(inventoryItemService.getById(anyLong())).thenAnswer(inv -> items.get(inv.getArgument(0)));
        when(inventoryItemService.updateById(any(InventoryItem.class))).thenAnswer(inv -> {
            InventoryItem upd = inv.getArgument(0);
            InventoryItem cur = items.get(upd.getId());
            if (cur == null) {
                return false;
            }
            cur.setPicture(upd.getPicture());
            return true;
        });

        // 模拟内存版 S3 / Cloudflare R2（含普通上传、拷贝、删除及完整 Multipart 协议）
        when(s3.doesObjectExist(anyString(), anyString())).thenAnswer(inv -> r2Objects.containsKey(inv.getArgument(1)));
        when(s3.putObject(anyString(), anyString(), any(InputStream.class), any(ObjectMetadata.class))).thenAnswer(inv -> {
            String key = inv.getArgument(1);
            InputStream in = inv.getArgument(2);
            r2Objects.put(key, in.readAllBytes());
            putObjectCalls.incrementAndGet();
            return new PutObjectResult();
        });
        when(s3.getObjectMetadata(anyString(), anyString())).thenAnswer(inv -> {
            byte[] bytes = r2Objects.get(inv.getArgument(1));
            ObjectMetadata meta = new ObjectMetadata();
            meta.setContentLength(bytes == null ? 0 : bytes.length);
            return meta;
        });
        when(s3.getObject(anyString(), anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(1);
            byte[] bytes = r2Objects.get(key);
            S3Object obj = new S3Object();
            obj.setKey(key);
            obj.setObjectContent(new ByteArrayInputStream(bytes));
            return obj;
        });
        when(s3.copyObject(anyString(), anyString(), anyString(), anyString())).thenAnswer(inv -> {
            String src = inv.getArgument(1);
            String dst = inv.getArgument(3);
            r2Objects.put(dst, Arrays.copyOf(r2Objects.get(src), r2Objects.get(src).length));
            return new CopyObjectResult();
        });
        doAnswer(inv -> {
            r2Objects.remove(inv.getArgument(1));
            return null;
        }).when(s3).deleteObject(anyString(), anyString());

        when(s3.initiateMultipartUpload(any(InitiateMultipartUploadRequest.class))).thenAnswer(inv -> {
            String s3UploadId = "s3-" + UUID.randomUUID();
            multipartBuffers.put(s3UploadId, new TreeMap<>());
            InitiateMultipartUploadResult res = new InitiateMultipartUploadResult();
            res.setUploadId(s3UploadId);
            return res;
        });
        when(s3.generatePresignedUrl(any(GeneratePresignedUrlRequest.class))).thenAnswer(inv -> {
            GeneratePresignedUrlRequest req = inv.getArgument(0);
            return URI.create("https://r2.lqzc.example.com/" + req.getKey()
                    + "?uploadId=" + req.getRequestParameters().get("uploadId")
                    + "&partNumber=" + req.getRequestParameters().get("partNumber")).toURL();
        });
        when(s3.uploadPart(any(UploadPartRequest.class))).thenAnswer(inv -> {
            UploadPartRequest req = inv.getArgument(0);
            byte[] data = req.getInputStream().readNBytes((int) req.getPartSize());
            multipartBuffers.get(req.getUploadId()).put(req.getPartNumber(), data);
            UploadPartResult res = new UploadPartResult();
            res.setPartNumber(req.getPartNumber());
            res.setETag("etag-" + req.getPartNumber() + "-" + data.length);
            return res;
        });
        when(s3.listParts(any(ListPartsRequest.class))).thenAnswer(inv -> {
            ListPartsRequest req = inv.getArgument(0);
            NavigableMap<Integer, byte[]> partsMap = multipartBuffers.get(req.getUploadId());
            if (partsMap == null) {
                throw new AmazonS3Exception("NoSuchUpload");
            }
            PartListing listing = new PartListing();
            listing.setTruncated(false);
            List<PartSummary> summaries = new ArrayList<>();
            for (Map.Entry<Integer, byte[]> entry : partsMap.entrySet()) {
                PartSummary ps = new PartSummary();
                ps.setPartNumber(entry.getKey());
                ps.setSize(entry.getValue().length);
                ps.setETag("etag-" + entry.getKey() + "-" + entry.getValue().length);
                summaries.add(ps);
            }
            listing.setParts(summaries);
            return listing;
        });
        when(s3.completeMultipartUpload(any(CompleteMultipartUploadRequest.class))).thenAnswer(inv -> {
            CompleteMultipartUploadRequest req = inv.getArgument(0);
            NavigableMap<Integer, byte[]> partsMap = multipartBuffers.remove(req.getUploadId());
            ByteArrayOutputStream merged = new ByteArrayOutputStream();
            for (PartETag tag : req.getPartETags()) {
                merged.write(partsMap.get(tag.getPartNumber()));
            }
            r2Objects.put(req.getKey(), merged.toByteArray());
            return new CompleteMultipartUploadResult();
        });
        doAnswer(inv -> {
            AbortMultipartUploadRequest req = inv.getArgument(0);
            multipartBuffers.remove(req.getUploadId());
            abortedUploadIds.add(req.getUploadId());
            return null;
        }).when(s3).abortMultipartUpload(any(AbortMultipartUploadRequest.class));

        // 模拟 Redis KV + ZSet + Redisson 分布式锁
        ValueOperations<String, String> valOps = mock(ValueOperations.class);
        ZSetOperations<String, String> zsetOps = mock(ZSetOperations.class);
        when(redis.opsForValue()).thenReturn(valOps);
        when(redis.opsForZSet()).thenReturn(zsetOps);
        when(valOps.get(anyString())).thenAnswer(inv -> redisKv.get(inv.getArgument(0)));
        doAnswer(inv -> {
            redisKv.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valOps).set(anyString(), anyString(), anyLong(), any());
        when(redis.delete(anyString())).thenAnswer(inv -> redisKv.remove(inv.getArgument(0)) != null);

        when(zsetOps.add(anyString(), anyString(), anyDouble())).thenAnswer(inv -> {
            redisZSets.computeIfAbsent(inv.getArgument(0), k -> new ConcurrentHashMap<>())
                    .put(inv.getArgument(1), inv.getArgument(2));
            return true;
        });
        when(zsetOps.remove(anyString(), any())).thenAnswer(inv -> {
            Map<String, Double> zset = redisZSets.get(inv.getArgument(0));
            if (zset == null) {
                return 0L;
            }
            Object[] members = (Object[]) inv.getRawArguments()[1];
            long removed = 0;
            for (Object m : members) {
                if (zset.remove(String.valueOf(m)) != null) {
                    removed++;
                }
            }
            return removed;
        });
        when(zsetOps.rangeByScore(anyString(), anyDouble(), anyDouble(), anyLong(), anyLong())).thenAnswer(inv -> {
            Map<String, Double> zset = redisZSets.getOrDefault(inv.getArgument(0), Collections.emptyMap());
            double min = inv.getArgument(1);
            double max = inv.getArgument(2);
            long limit = inv.getArgument(4);
            Set<String> matched = new LinkedHashSet<>();
            zset.entrySet().stream()
                    .filter(e -> e.getValue() >= min && e.getValue() <= max)
                    .sorted(Map.Entry.comparingByValue())
                    .limit(limit)
                    .forEach(e -> matched.add(e.getKey()));
            return matched;
        });

        when(redisson.getLock(anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            ReentrantLock reentrant = locks.computeIfAbsent(key, k -> new ReentrantLock());
            RLock lock = mock(RLock.class);
            when(lock.tryLock(anyLong(), any())).thenAnswer(a ->
                    reentrant.tryLock(a.getArgument(0), a.getArgument(1)));
            when(lock.isHeldByCurrentThread()).thenAnswer(a -> reentrant.isHeldByCurrentThread());
            doAnswer(a -> {
                reentrant.unlock();
                return null;
            }).when(lock).unlock();
            return lock;
        });
    }

    @Test
    void singleUploadDeduplicatesIdenticalHdTileAndReleasesObjectOnlyWhenRefCountReachesZero() {
        byte[] hdTilePng = buildValidPngPayload(32 * 1024, (byte) 0x5A);

        MockMultipartFile wh1File = new MockMultipartFile("file", "warehouse1_Y12001.png", "image/png", hdTilePng);
        AssetUploadResp first = assetUploadService.uploadSingleAsset(wh1File, 1L, 1, 10L);
        assertFalse(first.getFastUpload());
        assertEquals(1, first.getReferenceCount());
        assertEquals(1, putObjectCalls.get());
        assertEquals(first.getUrl(), items.get(1L).getPicture());

        // 二号仓上传同一张高清纹理图（文件名不同但内容一致） -> 命中 SHA-256 秒传，零对象存储重复上传
        MockMultipartFile wh2File = new MockMultipartFile("file", "warehouse2_copy_Y12001.png", "image/png", hdTilePng);
        AssetUploadResp second = assetUploadService.uploadSingleAsset(wh2File, 2L, 1, 11L);
        assertTrue(second.getFastUpload());
        assertEquals(first.getStorageId(), second.getStorageId());
        assertEquals(2, second.getReferenceCount());
        assertEquals(1, putObjectCalls.get(), "相同内容的高清素材只应向 R2 物理上传 1 次");
        assertEquals(first.getUrl(), items.get(2L).getPicture());

        // 分片上传初始化遇到已存在哈希也应直接秒传返回
        ChunkUploadInitReq initReq = new ChunkUploadInitReq();
        initReq.setFileName("slab_duplicate.png");
        initReq.setFileSize((long) hdTilePng.length);
        initReq.setChunkSize((long) hdTilePng.length);
        initReq.setTotalChunks(1);
        initReq.setFileHash(first.getFileHash());
        ChunkUploadInitResp instantMultipart = assetUploadService.initMultipartUpload(initReq, 12L);
        assertTrue(instantMultipart.getFastUpload());
        assertEquals(3, instantMultipart.getAsset().getReferenceCount());

        // 依次删除前两个引用：底层 R2 对象依然保留；删除最后一个引用后物理对象自动释放
        String casKey = AssetUploadServiceImpl.buildCasObjectKey(first.getFileHash(), "png");
        assetUploadService.deleteAsset(first.getAssetId(), 10L);
        assertTrue(r2Objects.containsKey(casKey));

        assetUploadService.deleteAsset(second.getAssetId(), 11L);
        assertTrue(r2Objects.containsKey(casKey));

        assetUploadService.deleteAsset(instantMultipart.getAsset().getAssetId(), 12L);
        assertFalse(r2Objects.containsKey(casKey), "所有业务引用归零后应自动释放底层物理存储对象");
    }

    @Test
    void multipartUploadSupportsBreakpointResumePresignedUrlsAndIdempotentCompletion() throws Exception {
        int chunkSize = (int) AssetUploadServiceImpl.MIN_MULTIPART_CHUNK_SIZE_BYTES; // 5MB
        int totalSize = chunkSize * 2 + 512 * 1024; // 10.5MB，共 3 个分片
        byte[] largeSlabPng = buildValidPngPayload(totalSize, (byte) 0x3C);
        String expectedSha256 = HashUtils.sha256(new ByteArrayInputStream(largeSlabPng));

        ChunkUploadInitReq initReq = new ChunkUploadInitReq();
        initReq.setFileName("calacatta_gold_4k_slab.png");
        initReq.setFileSize((long) totalSize);
        initReq.setChunkSize((long) chunkSize);
        initReq.setTotalChunks(3);
        initReq.setFileHash(expectedSha256);
        initReq.setItemId(1L);
        initReq.setAssetType(1);

        // 1. 首次初始化：已上传分片为空
        ChunkUploadInitResp init1 = assetUploadService.initMultipartUpload(initReq, 77L);
        assertFalse(init1.getFastUpload());
        assertTrue(init1.getUploadedChunks().isEmpty());
        String uploadId = init1.getUploadId();

        ChunkUploadUrlResp partUrl = assetUploadService.createChunkUploadUrl(uploadId, 0, 77L);
        assertTrue(partUrl.getUploadUrl().contains("partNumber=1"));

        // 2. 上传第 0 片与第 2 片，模拟中间网络中断（第 1 片未传）
        byte[] part0 = Arrays.copyOfRange(largeSlabPng, 0, chunkSize);
        byte[] part1 = Arrays.copyOfRange(largeSlabPng, chunkSize, chunkSize * 2);
        byte[] part2 = Arrays.copyOfRange(largeSlabPng, chunkSize * 2, totalSize);

        assetUploadService.uploadChunkPart(uploadId, 0, new MockMultipartFile("file", "p0", "application/octet-stream", part0), 77L);
        assetUploadService.uploadChunkPart(uploadId, 2, new MockMultipartFile("file", "p2", "application/octet-stream", part2), 77L);

        // 未传齐时调用 complete 必须失败并指出缺失分片
        assertThrows(LianqingException.class, () -> assetUploadService.completeMultipartUpload(uploadId, 77L));

        // 3. 断网重连再次调用 initMultipartUpload -> 命中确定性 uploadId，准确返回已落盘的 [0, 2]
        ChunkUploadInitResp resumed = assetUploadService.initMultipartUpload(initReq, 77L);
        assertEquals(uploadId, resumed.getUploadId());
        assertEquals(List.of(0, 2), resumed.getUploadedChunks());

        // 4. 客户端仅补传缺失的第 1 片并调用 complete
        assetUploadService.uploadChunkPart(uploadId, 1, new MockMultipartFile("file", "p1", "application/octet-stream", part1), 77L);
        AssetUploadResp completed = assetUploadService.completeMultipartUpload(uploadId, 77L);

        assertEquals(expectedSha256, completed.getFileHash());
        assertEquals(totalSize, completed.getFileSize());
        assertEquals(completed.getUrl(), items.get(1L).getPicture());
        String casKey = AssetUploadServiceImpl.buildCasObjectKey(expectedSha256, "png");
        assertTrue(r2Objects.containsKey(casKey), "合并校验通过后应晋升至 CAS 内容寻址目录");

        // 5. 重复调用 complete 幂等返回同一结果
        AssetUploadResp duplicateComplete = assetUploadService.completeMultipartUpload(uploadId, 77L);
        assertEquals(completed.getAssetId(), duplicateComplete.getAssetId());
    }

    @Test
    void rejectsSpoofedMagicHeaderTamperedMultipartHashAndCleansExpiredOrphanSessions() {
        // 1. 伪造后缀名（内容为纯文本但命名为 .png）应被魔数签名直接拦截
        MockMultipartFile spoofed = new MockMultipartFile(
                "file", "fake_tile.png", "image/png", "not-a-real-png-header".getBytes(StandardCharsets.UTF_8));
        assertThrows(LianqingException.class, () -> assetUploadService.uploadSingleAsset(spoofed, 1L, 1, 1L));

        // 2. 分片合并后服务端流式重算 SHA-256 发现与客户端声明不一致 -> 拒绝入库并清理暂存对象
        byte[] realPng = buildValidPngPayload(64 * 1024, (byte) 0x21);
        String wrongHash = "a".repeat(64);

        ChunkUploadInitReq tamperedReq = new ChunkUploadInitReq();
        tamperedReq.setFileName("tampered.png");
        tamperedReq.setFileSize((long) realPng.length);
        tamperedReq.setChunkSize((long) realPng.length);
        tamperedReq.setTotalChunks(1);
        tamperedReq.setFileHash(wrongHash);

        ChunkUploadInitResp tamperedInit = assetUploadService.initMultipartUpload(tamperedReq, 55L);
        assetUploadService.uploadChunkPart(
                tamperedInit.getUploadId(), 0, new MockMultipartFile("file", "p0", "image/png", realPng), 55L);

        assertThrows(LianqingException.class,
                () -> assetUploadService.completeMultipartUpload(tamperedInit.getUploadId(), 55L));
        assertFalse(r2Objects.containsKey(AssetUploadServiceImpl.buildCasObjectKey(wrongHash, "png")));

        // 3. 过期未完成孤儿分片会话被定时清理任务回收并调用 S3 abortMultipartUpload
        ChunkUploadInitReq orphanReq = new ChunkUploadInitReq();
        orphanReq.setFileName("orphan.png");
        orphanReq.setFileSize((long) realPng.length);
        orphanReq.setChunkSize((long) realPng.length);
        orphanReq.setTotalChunks(1);
        orphanReq.setFileHash("b".repeat(64));
        ChunkUploadInitResp orphanInit = assetUploadService.initMultipartUpload(orphanReq, 66L);

        // 将会话过期时间拨回过去以模拟超时未合并
        String sessionKey = "asset:multipart:session:" + orphanInit.getUploadId();
        redisKv.computeIfPresent(sessionKey, (k, json) -> json.replaceAll("\"expiresAt\":\\d+", "\"expiresAt\":1000"));
        redisZSets.get("asset:multipart:expiry").put(orphanInit.getUploadId(), 1000.0);

        int cleaned = assetUploadService.cleanupExpiredMultipartSessions(10);
        assertEquals(1, cleaned);
        assertFalse(abortedUploadIds.isEmpty(), "超时未完成会话应触发远端 abortMultipartUpload 释放孤儿分片");
        assertNull(redisKv.get(sessionKey));
    }

    private void registerItem(Long id, String model) {
        InventoryItem item = new InventoryItem();
        item.setId(id);
        item.setModel(model);
        item.setVersion(0);
        items.put(id, item);
    }

    private static byte[] buildValidPngPayload(int size, byte fillByte) {
        byte[] bytes = new byte[size];
        Arrays.fill(bytes, fillByte);
        byte[] pngMagic = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(pngMagic, 0, bytes, 0, pngMagic.length);
        return bytes;
    }
}
