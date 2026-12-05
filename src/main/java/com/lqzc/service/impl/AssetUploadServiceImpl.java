package com.lqzc.service.impl;

import com.amazonaws.services.s3.model.PartSummary;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.lqzc.center.R2StorageCenter;
import com.lqzc.common.constant.RedisConstant;
import com.lqzc.common.domain.InventoryItem;
import com.lqzc.common.domain.MaterialAsset;
import com.lqzc.common.domain.StorageObject;
import com.lqzc.common.exception.LianqingException;
import com.lqzc.common.model.MultipartUploadSession;
import com.lqzc.common.req.ChunkUploadInitReq;
import com.lqzc.common.resp.AssetUploadResp;
import com.lqzc.common.resp.ChunkUploadInitResp;
import com.lqzc.common.resp.ChunkUploadUrlResp;
import com.lqzc.mapper.MaterialAssetMapper;
import com.lqzc.mapper.StorageObjectMapper;
import com.lqzc.service.AssetUploadService;
import com.lqzc.service.InventoryItemService;
import com.lqzc.service.MultipartUploadSessionStore;
import com.lqzc.utils.HashUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

@Slf4j
@Service
@RequiredArgsConstructor
public class AssetUploadServiceImpl implements AssetUploadService {

    public static final int ASSET_TYPE_MAIN_IMAGE = 1;
    /** S3/R2 协议要求除最后一片外，每个分片最小 5MB */
    public static final long MIN_MULTIPART_CHUNK_SIZE_BYTES = 5L * 1024 * 1024;
    public static final long MAX_CHUNK_SIZE_BYTES = 50L * 1024 * 1024;
    public static final long MAX_SINGLE_UPLOAD_BYTES = 50L * 1024 * 1024;
    public static final long MAX_TOTAL_FILE_SIZE_BYTES = 2L * 1024 * 1024 * 1024;
    public static final int MAX_CHUNK_COUNT = 10_000;
    private static final long PART_URL_EXPIRY_MINUTES = 15L;
    private static final String CAS_OBJECT_PREFIX = "assets/cas/";
    private static final String MULTIPART_STAGING_PREFIX = "assets/multipart/";

    private final StorageObjectMapper storageObjectMapper;
    private final MaterialAssetMapper materialAssetMapper;
    private final InventoryItemService inventoryItemService;
    private final MultipartUploadSessionStore sessionStore;
    private final R2StorageCenter r2StorageCenter;
    private final RedissonClient redissonClient;
    private final PlatformTransactionManager transactionManager;

    @Override
    public AssetUploadResp checkFastUpload(String fileHash, Long fileSize) {
        if (!HashUtils.isValidSha256(fileHash) || fileSize == null || fileSize <= 0) {
            throw new LianqingException("文件哈希或大小参数非法");
        }
        String normalizedHash = fileHash.toLowerCase(Locale.ROOT);
        StorageObject reusable = findReusableStorage(normalizedHash, fileSize);
        if (reusable == null) {
            return null;
        }
        return AssetUploadResp.builder()
                .storageId(reusable.getId())
                .url(reusable.getPublicUrl())
                .fileHash(reusable.getFileHash())
                .fileSize(reusable.getFileSize())
                .mimeType(reusable.getMimeType())
                .fastUpload(true)
                .referenceCount(reusable.getReferenceCount())
                .build();
    }

    @Override
    public AssetUploadResp uploadSingleAsset(MultipartFile file, Long itemId, Integer assetType, Long uploaderId) {
        if (file == null || file.isEmpty()) {
            throw new LianqingException("上传文件不能为空");
        }
        if (file.getSize() > MAX_SINGLE_UPLOAD_BYTES) {
            throw new LianqingException("文件超过 50MB，请使用分片断点续传接口上传");
        }
        String originalName = HashUtils.normalizeFileName(file.getOriginalFilename());
        String extension = HashUtils.extractAndValidateExtension(originalName);
        String mimeType = HashUtils.resolveMimeType(extension);
        int resolvedAssetType = normalizeAssetType(assetType);
        validateTargetItemIfPresent(itemId);

        Path stagedFile = null;
        try {
            stagedFile = stageMultipartFile(file, extension);
            long actualSize = Files.size(stagedFile);
            if (actualSize <= 0) {
                throw new LianqingException("上传文件内容为空");
            }
            String fileHash = validateAndHashLocalFile(stagedFile, extension);

            RLock hashLock = redissonClient.getLock(RedisConstant.ASSET_HASH_LOCK_PREFIX + fileHash);
            boolean locked = hashLock.tryLock(10, TimeUnit.SECONDS);
            if (!locked) {
                throw new LianqingException("相同素材正在入库处理中，请稍后重试");
            }
            try {
                Path finalStaged = stagedFile;
                return tx().execute(status -> {
                    StorageObject reusable = findReusableStorage(fileHash, actualSize);
                    if (reusable != null) {
                        storageObjectMapper.incrementRefCount(reusable.getId());
                        StorageObject latest = storageObjectMapper.selectById(reusable.getId());
                        MaterialAsset asset = insertMaterialAsset(
                                itemId, latest.getId(), originalName, extension, resolvedAssetType, uploaderId, true);
                        bindItemMainPictureIfNeeded(itemId, resolvedAssetType, latest.getPublicUrl());
                        return toAssetUploadResp(asset, latest, true);
                    }

                    String casKey = buildCasObjectKey(fileHash, extension);
                    String publicUrl;
                    if (r2StorageCenter.objectExists(casKey)) {
                        publicUrl = r2StorageCenter.buildPublicUrl(casKey);
                    } else {
                        try (InputStream in = Files.newInputStream(finalStaged)) {
                            publicUrl = r2StorageCenter.uploadObject(casKey, in, actualSize, mimeType);
                        } catch (IOException e) {
                            throw new LianqingException("读取暂存素材文件失败");
                        }
                    }

                    StorageObject storage = upsertPhysicalStorage(fileHash, actualSize, mimeType, casKey, publicUrl);
                    MaterialAsset asset = insertMaterialAsset(
                            itemId, storage.getId(), originalName, extension, resolvedAssetType, uploaderId, false);
                    bindItemMainPictureIfNeeded(itemId, resolvedAssetType, storage.getPublicUrl());
                    return toAssetUploadResp(asset, storage, false);
                });
            } finally {
                if (hashLock.isHeldByCurrentThread()) {
                    hashLock.unlock();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LianqingException("等待素材去重锁被中断");
        } catch (LianqingException e) {
            throw e;
        } catch (Exception e) {
            log.error("单文件素材上传失败: fileName={}", originalName, e);
            throw new LianqingException("素材上传失败，请稍后重试");
        } finally {
            deleteQuietly(stagedFile);
        }
    }

    @Override
    public ChunkUploadInitResp initMultipartUpload(ChunkUploadInitReq req, Long uploaderId) {
        MultipartUploadSession requested = buildRequestedSession(req, uploaderId);
        validateTargetItemIfPresent(requested.getItemId());

        RLock sessionLock = redissonClient.getLock(RedisConstant.MULTIPART_COMPLETE_LOCK_PREFIX + requested.getUploadId());
        RLock hashLock = redissonClient.getLock(RedisConstant.ASSET_HASH_LOCK_PREFIX + requested.getFileHash());
        boolean sessionLocked = false;
        boolean hashLocked = false;
        try {
            sessionLocked = sessionLock.tryLock(10, TimeUnit.SECONDS);
            if (!sessionLocked) {
                throw new LianqingException("该分片上传任务正在操作中，请稍后重试");
            }
            hashLocked = hashLock.tryLock(10, TimeUnit.SECONDS);
            if (!hashLocked) {
                throw new LianqingException("相同高清素材正在处理中，请稍后重试");
            }

            // 1. 内容哈希去重秒传检测：若物理对象已存活，直接复用并增加引用计数，免去全部分片传输
            StorageObject reusable = findReusableStorage(requested.getFileHash(), requested.getFileSize());
            if (reusable != null) {
                AssetUploadResp fastResp = tx().execute(status -> {
                    storageObjectMapper.incrementRefCount(reusable.getId());
                    StorageObject latest = storageObjectMapper.selectById(reusable.getId());
                    MaterialAsset asset = insertMaterialAsset(
                            requested.getItemId(),
                            latest.getId(),
                            requested.getFileName(),
                            requested.getFileExtension(),
                            requested.getAssetType(),
                            uploaderId,
                            true
                    );
                    bindItemMainPictureIfNeeded(requested.getItemId(), requested.getAssetType(), latest.getPublicUrl());
                    return toAssetUploadResp(asset, latest, true);
                });
                return ChunkUploadInitResp.builder()
                        .fastUpload(true)
                        .uploadId(null)
                        .uploadedChunks(Collections.emptyList())
                        .totalChunks(requested.getTotalChunks())
                        .chunkSize(requested.getChunkSize())
                        .asset(fastResp)
                        .build();
            }

            // 2. 断点续传检测：若存在同一确定性 uploadId 会话，向对象存储查询已成功落盘的分片列表
            MultipartUploadSession existing = sessionStore.get(requested.getUploadId());
            if (existing != null && existing.getCompletedAssetId() == null) {
                ensureSessionMatches(existing, requested);
                try {
                    List<Integer> uploadedChunks = existing.isObjectMerged()
                            ? IntStream.range(0, existing.getTotalChunks()).boxed().toList()
                            : queryValidUploadedChunkIndexes(existing);
                    return ChunkUploadInitResp.builder()
                            .fastUpload(false)
                            .uploadId(existing.getUploadId())
                            .uploadedChunks(uploadedChunks)
                            .totalChunks(existing.getTotalChunks())
                            .chunkSize(existing.getChunkSize())
                            .asset(null)
                            .build();
                } catch (Exception e) {
                    log.warn("远端历史分片会话已失效，自动重建: uploadId={}", existing.getUploadId(), e);
                    abortRemoteMultipartQuietly(existing);
                    sessionStore.delete(existing.getUploadId());
                }
            }

            // 3. 初始化新的 S3/R2 Multipart 会话
            String s3UploadId = r2StorageCenter.initiateMultipartUpload(
                    requested.getStagingObjectKey(), requested.getMimeType());
            requested.setS3UploadId(s3UploadId);
            sessionStore.save(requested);
            return ChunkUploadInitResp.builder()
                    .fastUpload(false)
                    .uploadId(requested.getUploadId())
                    .uploadedChunks(Collections.emptyList())
                    .totalChunks(requested.getTotalChunks())
                    .chunkSize(requested.getChunkSize())
                    .asset(null)
                    .build();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LianqingException("初始化分片上传被中断");
        } finally {
            if (hashLocked && hashLock.isHeldByCurrentThread()) {
                hashLock.unlock();
            }
            if (sessionLocked && sessionLock.isHeldByCurrentThread()) {
                sessionLock.unlock();
            }
        }
    }

    @Override
    public ChunkUploadUrlResp createChunkUploadUrl(String uploadId, Integer chunkIndex, Long uploaderId) {
        MultipartUploadSession session = getOwnedSession(uploadId, uploaderId);
        if (session.isObjectMerged() || session.getCompletedAssetId() != null) {
            throw new LianqingException("文件分片已合并完成，无需继续上传");
        }
        validateChunkIndex(session, chunkIndex);
        int partNumber = chunkIndex + 1;
        long expiryMs = TimeUnit.MINUTES.toMillis(PART_URL_EXPIRY_MINUTES);
        String presignedUrl = r2StorageCenter.generatePresignedPartUploadUrl(
                session.getStagingObjectKey(), session.getS3UploadId(), partNumber, expiryMs);
        return ChunkUploadUrlResp.builder()
                .uploadId(uploadId)
                .chunkIndex(chunkIndex)
                .partNumber(partNumber)
                .uploadUrl(presignedUrl)
                .expiresAt(System.currentTimeMillis() + expiryMs)
                .build();
    }

    @Override
    public String uploadChunkPart(String uploadId, Integer chunkIndex, MultipartFile chunkFile, Long uploaderId) {
        if (chunkFile == null || chunkFile.isEmpty()) {
            throw new LianqingException("分片内容不能为空");
        }
        MultipartUploadSession session = getOwnedSession(uploadId, uploaderId);
        if (session.isObjectMerged() || session.getCompletedAssetId() != null) {
            throw new LianqingException("文件分片已合并完成，无需继续上传");
        }
        validateChunkIndex(session, chunkIndex);
        long expectedSize = expectedChunkSize(session, chunkIndex);
        if (chunkFile.getSize() != expectedSize) {
            throw new LianqingException("第 " + chunkIndex + " 片大小不匹配，期望 " + expectedSize + " 字节");
        }
        try (InputStream in = chunkFile.getInputStream()) {
            return r2StorageCenter.uploadPart(
                    session.getStagingObjectKey(),
                    session.getS3UploadId(),
                    chunkIndex + 1,
                    in,
                    expectedSize
            ).getETag();
        } catch (IOException e) {
            throw new LianqingException("读取上传分片数据流失败");
        }
    }

    @Override
    public List<Integer> listUploadedChunks(String uploadId, Long uploaderId) {
        MultipartUploadSession session = getOwnedSession(uploadId, uploaderId);
        if (session.isObjectMerged() || session.getCompletedAssetId() != null) {
            return IntStream.range(0, session.getTotalChunks()).boxed().toList();
        }
        return queryValidUploadedChunkIndexes(session);
    }

    @Override
    public AssetUploadResp completeMultipartUpload(String uploadId, Long uploaderId) {
        validateUploadId(uploadId);
        RLock sessionLock = redissonClient.getLock(RedisConstant.MULTIPART_COMPLETE_LOCK_PREFIX + uploadId);
        boolean sessionLocked = false;
        try {
            sessionLocked = sessionLock.tryLock(15, TimeUnit.SECONDS);
            if (!sessionLocked) {
                throw new LianqingException("分片合并正在进行中，请勿重复提交");
            }

            MultipartUploadSession session = getOwnedSession(uploadId, uploaderId);
            if (session.getCompletedAssetId() != null) {
                return loadCompletedResponse(session);
            }

            // 1. 校验全部分片完整性并触发 S3 服务端合并
            if (!session.isObjectMerged()) {
                List<PartSummary> parts = r2StorageCenter.listUploadedParts(
                        session.getStagingObjectKey(), session.getS3UploadId());
                validateAllUploadedParts(session, parts);
                r2StorageCenter.completeMultipartUpload(
                        session.getStagingObjectKey(), session.getS3UploadId(), parts);
                session.setObjectMerged(true);
                sessionStore.save(session);
            }

            // 2. 服务端权威流式校验：核对合并后总字节数、文件头魔数签名与真实 SHA-256
            long mergedSize = r2StorageCenter.getObjectSize(session.getStagingObjectKey());
            if (mergedSize != session.getFileSize()) {
                cleanupCorruptedStagingObject(session);
                throw new LianqingException("合并后的文件大小与预期不一致");
            }
            String actualSha256 = verifyRemoteObjectSignatureAndSha256(
                    session.getStagingObjectKey(), session.getFileExtension());
            if (!actualSha256.equalsIgnoreCase(session.getFileHash())) {
                cleanupCorruptedStagingObject(session);
                throw new LianqingException("合并后文件 SHA-256 校验不通过，疑似分片损坏或内容篡改");
            }

            // 3. 在哈希锁保护下晋升至 CAS 内容寻址去重池，并提交数据库事务
            RLock hashLock = redissonClient.getLock(RedisConstant.ASSET_HASH_LOCK_PREFIX + session.getFileHash());
            boolean hashLocked = hashLock.tryLock(15, TimeUnit.SECONDS);
            if (!hashLocked) {
                throw new LianqingException("相同高清素材正在入库中，请稍后重试");
            }
            try {
                String casKey = buildCasObjectKey(session.getFileHash(), session.getFileExtension());
                boolean alreadyExistedInCas = r2StorageCenter.objectExists(casKey);
                if (!alreadyExistedInCas) {
                    r2StorageCenter.copyObject(session.getStagingObjectKey(), casKey);
                }
                String publicUrl = r2StorageCenter.buildPublicUrl(casKey);

                AssetUploadResp resp = tx().execute(status -> {
                    StorageObject storage = upsertPhysicalStorage(
                            session.getFileHash(), session.getFileSize(), session.getMimeType(), casKey, publicUrl);
                    MaterialAsset asset = insertMaterialAsset(
                            session.getItemId(),
                            storage.getId(),
                            session.getFileName(),
                            session.getFileExtension(),
                            session.getAssetType(),
                            session.getUploaderId(),
                            alreadyExistedInCas
                    );
                    bindItemMainPictureIfNeeded(session.getItemId(), session.getAssetType(), storage.getPublicUrl());
                    return toAssetUploadResp(asset, storage, alreadyExistedInCas);
                });

                // 清理临时合并对象与过期索引，保留已完成幂等记录
                deleteRemoteObjectQuietly(session.getStagingObjectKey());
                session.setCompletedAssetId(resp.getAssetId());
                sessionStore.save(session);
                sessionStore.removeFromExpiryIndex(uploadId);
                return resp;
            } finally {
                if (hashLock.isHeldByCurrentThread()) {
                    hashLock.unlock();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LianqingException("合并分片上传任务被中断");
        } finally {
            if (sessionLocked && sessionLock.isHeldByCurrentThread()) {
                sessionLock.unlock();
            }
        }
    }

    @Override
    public void abortMultipartUpload(String uploadId, Long uploaderId) {
        validateUploadId(uploadId);
        RLock sessionLock = redissonClient.getLock(RedisConstant.MULTIPART_COMPLETE_LOCK_PREFIX + uploadId);
        boolean locked = false;
        try {
            locked = sessionLock.tryLock(5, TimeUnit.SECONDS);
            if (!locked) {
                throw new LianqingException("上传任务正在合并中，暂时无法取消");
            }
            MultipartUploadSession session = getOwnedSession(uploadId, uploaderId);
            if (session.getCompletedAssetId() != null) {
                throw new LianqingException("文件已完成上传入库，无法取消");
            }
            abortRemoteMultipartQuietly(session);
            sessionStore.delete(uploadId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LianqingException("取消分片上传被中断");
        } finally {
            if (locked && sessionLock.isHeldByCurrentThread()) {
                sessionLock.unlock();
            }
        }
    }

    @Override
    public void deleteAsset(Long assetId, Long operatorId) {
        if (assetId == null || assetId <= 0) {
            throw new LianqingException("素材ID非法");
        }
        MaterialAsset asset = materialAssetMapper.selectById(assetId);
        if (asset == null || !Objects.equals(asset.getStatus(), 1)) {
            throw new LianqingException("素材不存在或已删除");
        }
        StorageObject storage = storageObjectMapper.selectById(asset.getStorageId());
        if (storage == null) {
            MaterialAsset update = new MaterialAsset();
            update.setId(assetId);
            update.setStatus(0);
            update.setUpdateTime(new Date());
            materialAssetMapper.updateById(update);
            return;
        }

        RLock hashLock = redissonClient.getLock(RedisConstant.ASSET_HASH_LOCK_PREFIX + storage.getFileHash());
        boolean locked = false;
        try {
            locked = hashLock.tryLock(10, TimeUnit.SECONDS);
            if (!locked) {
                throw new LianqingException("素材正在被并发操作，请稍后重试");
            }
            String objectKeyToDelete = tx().execute(status -> {
                MaterialAsset freshAsset = materialAssetMapper.selectById(assetId);
                if (freshAsset == null || !Objects.equals(freshAsset.getStatus(), 1)) {
                    return null;
                }
                MaterialAsset markDeleted = new MaterialAsset();
                markDeleted.setId(assetId);
                markDeleted.setStatus(0);
                markDeleted.setUpdateTime(new Date());
                materialAssetMapper.updateById(markDeleted);

                storageObjectMapper.decrementRefCount(storage.getId());
                StorageObject latestStorage = storageObjectMapper.selectById(storage.getId());
                if (latestStorage != null && (latestStorage.getReferenceCount() == null || latestStorage.getReferenceCount() <= 0)) {
                    StorageObject releaseUpdate = new StorageObject();
                    releaseUpdate.setId(latestStorage.getId());
                    releaseUpdate.setStatus(0);
                    releaseUpdate.setUpdateTime(new Date());
                    storageObjectMapper.updateById(releaseUpdate);
                    return latestStorage.getObjectKey();
                }
                return null;
            });

            if (objectKeyToDelete != null) {
                deleteRemoteObjectQuietly(objectKeyToDelete);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LianqingException("删除素材被中断");
        } finally {
            if (locked && hashLock.isHeldByCurrentThread()) {
                hashLock.unlock();
            }
        }
    }

    @Override
    public int cleanupExpiredMultipartSessions(int batchSize) {
        List<String> expiredIds = sessionStore.findExpired(System.currentTimeMillis(), batchSize);
        int cleaned = 0;
        for (String uploadId : expiredIds) {
            RLock lock = redissonClient.getLock(RedisConstant.MULTIPART_COMPLETE_LOCK_PREFIX + uploadId);
            boolean locked = false;
            try {
                locked = lock.tryLock(1, TimeUnit.SECONDS);
                if (!locked) {
                    continue;
                }
                MultipartUploadSession session = sessionStore.get(uploadId);
                if (session == null) {
                    sessionStore.removeFromExpiryIndex(uploadId);
                    continue;
                }
                if (session.getCompletedAssetId() != null) {
                    sessionStore.removeFromExpiryIndex(uploadId);
                    continue;
                }
                if (session.getExpiresAt() != null && session.getExpiresAt() > System.currentTimeMillis()) {
                    continue;
                }
                abortRemoteMultipartQuietly(session);
                sessionStore.delete(uploadId);
                cleaned++;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                log.warn("清理过期分片会话异常: uploadId={}", uploadId, e);
            } finally {
                if (locked && lock.isHeldByCurrentThread()) {
                    lock.unlock();
                }
            }
        }
        return cleaned;
    }

    // ==================== 内部支撑逻辑 ====================

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactionManager);
    }

    private StorageObject findReusableStorage(String fileHash, long fileSize) {
        StorageObject storage = storageObjectMapper.selectOne(
                new LambdaQueryWrapper<StorageObject>()
                        .eq(StorageObject::getFileHash, fileHash)
                        .eq(StorageObject::getFileSize, fileSize)
                        .eq(StorageObject::getStatus, 1)
                        .gt(StorageObject::getReferenceCount, 0)
        );
        if (storage == null) {
            return null;
        }
        if (!r2StorageCenter.objectExists(storage.getObjectKey())) {
            return null;
        }
        return storage;
    }

    private StorageObject upsertPhysicalStorage(String fileHash,
                                                long fileSize,
                                                String mimeType,
                                                String objectKey,
                                                String publicUrl) {
        StorageObject existing = storageObjectMapper.selectOne(
                new LambdaQueryWrapper<StorageObject>().eq(StorageObject::getFileHash, fileHash)
        );
        Date now = new Date();
        if (existing != null) {
            StorageObject update = new StorageObject();
            update.setId(existing.getId());
            update.setFileSize(fileSize);
            update.setMimeType(mimeType);
            update.setObjectKey(objectKey);
            update.setPublicUrl(publicUrl);
            update.setStatus(1);
            update.setReferenceCount((existing.getReferenceCount() == null ? 0 : existing.getReferenceCount()) + 1);
            update.setUpdateTime(now);
            storageObjectMapper.updateById(update);
            return storageObjectMapper.selectById(existing.getId());
        }
        StorageObject created = new StorageObject();
        created.setFileHash(fileHash);
        created.setFileSize(fileSize);
        created.setMimeType(mimeType);
        created.setObjectKey(objectKey);
        created.setPublicUrl(publicUrl);
        created.setReferenceCount(1);
        created.setStatus(1);
        created.setCreateTime(now);
        created.setUpdateTime(now);
        storageObjectMapper.insert(created);
        return created;
    }

    private MaterialAsset insertMaterialAsset(Long itemId,
                                              Long storageId,
                                              String originalName,
                                              String extension,
                                              int assetType,
                                              Long uploaderId,
                                              boolean fastUpload) {
        Date now = new Date();
        MaterialAsset asset = new MaterialAsset();
        asset.setItemId(itemId);
        asset.setStorageId(storageId);
        asset.setOriginalName(originalName);
        asset.setFileExtension(extension);
        asset.setAssetType(assetType);
        asset.setUploaderId(uploaderId);
        asset.setFastUpload(fastUpload ? 1 : 0);
        asset.setStatus(1);
        asset.setCreateTime(now);
        asset.setUpdateTime(now);
        materialAssetMapper.insert(asset);
        return asset;
    }

    private void bindItemMainPictureIfNeeded(Long itemId, int assetType, String publicUrl) {
        if (itemId == null || assetType != ASSET_TYPE_MAIN_IMAGE) {
            return;
        }
        InventoryItem item = inventoryItemService.getById(itemId);
        if (item == null) {
            throw new LianqingException("关联的瓷砖商品不存在: " + itemId);
        }
        InventoryItem update = new InventoryItem();
        update.setId(itemId);
        update.setPicture(publicUrl);
        update.setVersion(item.getVersion());
        update.setUpdateTime(new Date());
        if (!inventoryItemService.updateById(update)) {
            throw new LianqingException("更新商品主图失败，请重试");
        }
    }

    private void validateTargetItemIfPresent(Long itemId) {
        if (itemId == null) {
            return;
        }
        if (itemId <= 0 || inventoryItemService.getById(itemId) == null) {
            throw new LianqingException("关联的瓷砖商品不存在: " + itemId);
        }
    }

    private MultipartUploadSession buildRequestedSession(ChunkUploadInitReq req, Long uploaderId) {
        if (req == null) {
            throw new LianqingException("初始化分片上传参数不能为空");
        }
        if (req.getFileSize() == null || req.getFileSize() <= 0 || req.getFileSize() > MAX_TOTAL_FILE_SIZE_BYTES) {
            throw new LianqingException("文件大小非法或超过上限");
        }
        if (req.getChunkSize() == null || req.getChunkSize() <= 0 || req.getChunkSize() > MAX_CHUNK_SIZE_BYTES) {
            throw new LianqingException("分片大小非法");
        }
        if (req.getTotalChunks() == null || req.getTotalChunks() <= 0 || req.getTotalChunks() > MAX_CHUNK_COUNT) {
            throw new LianqingException("分片数量非法");
        }
        if (req.getTotalChunks() > 1 && req.getChunkSize() < MIN_MULTIPART_CHUNK_SIZE_BYTES) {
            throw new LianqingException("多分片上传时除最后一片外，分片大小不能小于 5MB");
        }
        long expectedChunks = (req.getFileSize() + req.getChunkSize() - 1) / req.getChunkSize();
        if (expectedChunks != req.getTotalChunks()) {
            throw new LianqingException("分片总数与文件大小及分片大小不匹配");
        }
        if (!HashUtils.isValidSha256(req.getFileHash())) {
            throw new LianqingException("完整文件 SHA-256 格式非法");
        }

        String fileName = HashUtils.normalizeFileName(req.getFileName());
        String extension = HashUtils.extractAndValidateExtension(fileName);
        String mimeType = HashUtils.resolveMimeType(extension);
        int assetType = normalizeAssetType(req.getAssetType());
        String fileHash = req.getFileHash().toLowerCase(Locale.ROOT);
        long owner = uploaderId == null ? 0L : uploaderId;

        String uploadId = HashUtils.sha256(
                owner + ":" + (req.getItemId() == null ? 0L : req.getItemId())
                        + ":" + assetType + ":" + fileName + ":" + req.getFileSize()
                        + ":" + req.getChunkSize() + ":" + req.getTotalChunks() + ":" + fileHash
        );
        long now = System.currentTimeMillis();

        return MultipartUploadSession.builder()
                .uploadId(uploadId)
                .s3UploadId(null)
                .uploaderId(owner)
                .itemId(req.getItemId())
                .assetType(assetType)
                .fileName(fileName)
                .fileExtension(extension)
                .mimeType(mimeType)
                .fileSize(req.getFileSize())
                .chunkSize(req.getChunkSize())
                .totalChunks(req.getTotalChunks())
                .fileHash(fileHash)
                .stagingObjectKey(MULTIPART_STAGING_PREFIX + owner + "/" + uploadId + "." + extension)
                .createdAt(now)
                .expiresAt(now + TimeUnit.HOURS.toMillis(MultipartUploadSessionStore.CHUNK_UPLOAD_RETENTION_HOURS))
                .objectMerged(false)
                .completedAssetId(null)
                .build();
    }

    private MultipartUploadSession getOwnedSession(String uploadId, Long uploaderId) {
        validateUploadId(uploadId);
        MultipartUploadSession session = sessionStore.get(uploadId);
        if (session == null) {
            throw new LianqingException("分片上传会话不存在或已过期");
        }
        long expectedOwner = uploaderId == null ? 0L : uploaderId;
        if (!Objects.equals(session.getUploaderId(), expectedOwner)) {
            throw new LianqingException("无权访问该分片上传会话");
        }
        return session;
    }

    private List<Integer> queryValidUploadedChunkIndexes(MultipartUploadSession session) {
        return r2StorageCenter.listUploadedParts(session.getStagingObjectKey(), session.getS3UploadId())
                .stream()
                .filter(part -> part.getPartNumber() >= 1 && part.getPartNumber() <= session.getTotalChunks())
                .filter(part -> part.getSize() == expectedChunkSize(session, part.getPartNumber() - 1))
                .map(part -> part.getPartNumber() - 1)
                .sorted()
                .toList();
    }

    private void validateAllUploadedParts(MultipartUploadSession session, List<PartSummary> parts) {
        if (parts.size() != session.getTotalChunks()) {
            throw new LianqingException("分片尚未上传完整：期望 " + session.getTotalChunks() + " 片，实际 " + parts.size() + " 片");
        }
        for (int i = 0; i < parts.size(); i++) {
            PartSummary part = parts.get(i);
            int expectedPartNumber = i + 1;
            if (part.getPartNumber() != expectedPartNumber) {
                throw new LianqingException("分片不连续，缺少第 " + i + " 片");
            }
            long expectedSize = expectedChunkSize(session, i);
            if (part.getSize() != expectedSize) {
                throw new LianqingException("第 " + i + " 片字节数异常，期望 " + expectedSize + " 字节");
            }
            if (!StringUtils.hasText(part.getETag())) {
                throw new LianqingException("第 " + i + " 片缺少 ETag 校验标识");
            }
        }
    }

    private String verifyRemoteObjectSignatureAndSha256(String objectKey, String extension) {
        try (InputStream in = r2StorageCenter.openObjectStream(objectKey)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] header = in.readNBytes(16);
            HashUtils.validateMagicHeader(header, extension);
            digest.update(header);

            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (LianqingException e) {
            throw e;
        } catch (Exception e) {
            log.error("流式校验合并对象失败: objectKey={}", objectKey, e);
            throw new LianqingException("校验上传素材内容失败");
        }
    }

    private AssetUploadResp loadCompletedResponse(MultipartUploadSession session) {
        MaterialAsset asset = materialAssetMapper.selectById(session.getCompletedAssetId());
        if (asset == null) {
            throw new LianqingException("已完成上传记录不存在");
        }
        StorageObject storage = storageObjectMapper.selectById(asset.getStorageId());
        if (storage == null) {
            throw new LianqingException("底层存储对象记录不存在");
        }
        return toAssetUploadResp(asset, storage, Objects.equals(asset.getFastUpload(), 1));
    }

    private void cleanupCorruptedStagingObject(MultipartUploadSession session) {
        deleteRemoteObjectQuietly(session.getStagingObjectKey());
        sessionStore.delete(session.getUploadId());
    }

    private void abortRemoteMultipartQuietly(MultipartUploadSession session) {
        try {
            if (session.isObjectMerged()) {
                r2StorageCenter.deleteObject(session.getStagingObjectKey());
            } else if (StringUtils.hasText(session.getS3UploadId())) {
                r2StorageCenter.abortMultipartUpload(session.getStagingObjectKey(), session.getS3UploadId());
            }
        } catch (Exception e) {
            log.warn("清理远端分片上传资源失败: uploadId={}", session.getUploadId(), e);
        }
    }

    private void deleteRemoteObjectQuietly(String objectKey) {
        try {
            r2StorageCenter.deleteObject(objectKey);
        } catch (Exception e) {
            log.warn("删除远端对象失败: objectKey={}", objectKey, e);
        }
    }

    private static Path stageMultipartFile(MultipartFile file, String extension) throws IOException {
        Path tempFile = Files.createTempFile("lqzc-asset-", "." + extension);
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, tempFile, StandardCopyOption.REPLACE_EXISTING);
        }
        return tempFile;
    }

    private static String validateAndHashLocalFile(Path stagedFile, String extension) throws IOException {
        try (InputStream in = Files.newInputStream(stagedFile)) {
            byte[] header = in.readNBytes(16);
            HashUtils.validateMagicHeader(header, extension);
        }
        try (InputStream in = Files.newInputStream(stagedFile)) {
            return HashUtils.sha256(in);
        }
    }

    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("清理本地临时上传文件失败: {}", path, e);
        }
    }

    private static void validateUploadId(String uploadId) {
        if (!HashUtils.isValidSha256(uploadId)) {
            throw new LianqingException("uploadId 格式非法");
        }
    }

    private static void validateChunkIndex(MultipartUploadSession session, Integer chunkIndex) {
        if (chunkIndex == null || chunkIndex < 0 || chunkIndex >= session.getTotalChunks()) {
            throw new LianqingException("分片序号超出合法范围");
        }
    }

    private static long expectedChunkSize(MultipartUploadSession session, int chunkIndex) {
        if (chunkIndex == session.getTotalChunks() - 1) {
            return session.getFileSize() - (long) chunkIndex * session.getChunkSize();
        }
        return session.getChunkSize();
    }

    private static void ensureSessionMatches(MultipartUploadSession existing, MultipartUploadSession requested) {
        boolean same = Objects.equals(existing.getUploadId(), requested.getUploadId())
                && Objects.equals(existing.getUploaderId(), requested.getUploaderId())
                && Objects.equals(existing.getItemId(), requested.getItemId())
                && Objects.equals(existing.getFileName(), requested.getFileName())
                && Objects.equals(existing.getFileSize(), requested.getFileSize())
                && Objects.equals(existing.getChunkSize(), requested.getChunkSize())
                && Objects.equals(existing.getTotalChunks(), requested.getTotalChunks())
                && Objects.equals(existing.getFileHash(), requested.getFileHash());
        if (!same) {
            throw new LianqingException("分片上传会话参数冲突，请重新发起上传");
        }
    }

    private static int normalizeAssetType(Integer assetType) {
        if (assetType == null) {
            return ASSET_TYPE_MAIN_IMAGE;
        }
        if (assetType < 1 || assetType > 3) {
            throw new LianqingException("素材类型非法，仅支持 1(主图/高清纹理)、2(铺贴效果图)、3(视频/规格手册)");
        }
        return assetType;
    }

    public static String buildCasObjectKey(String fileHash, String extension) {
        return CAS_OBJECT_PREFIX
                + fileHash.substring(0, 2) + "/"
                + fileHash.substring(2, 4) + "/"
                + fileHash + "." + extension;
    }

    private static AssetUploadResp toAssetUploadResp(MaterialAsset asset, StorageObject storage, boolean fastUpload) {
        return AssetUploadResp.builder()
                .assetId(asset.getId())
                .storageId(storage.getId())
                .itemId(asset.getItemId())
                .url(storage.getPublicUrl())
                .fileHash(storage.getFileHash())
                .fileSize(storage.getFileSize())
                .mimeType(storage.getMimeType())
                .fastUpload(fastUpload)
                .referenceCount(storage.getReferenceCount())
                .build();
    }
}
