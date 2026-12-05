package com.lqzc.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lqzc.common.constant.RedisConstant;
import com.lqzc.common.exception.LianqingException;
import com.lqzc.common.model.MultipartUploadSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 分片上传会话存储组件：使用 Redis String 存储会话元数据，ZSet 维护过期索引以清理未完成孤儿分片。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MultipartUploadSessionStore {

    public static final long CHUNK_UPLOAD_RETENTION_HOURS = 24L;
    /** 会话元数据保留时长略长于业务过期窗口，确保清理任务在过期后仍能读取 s3UploadId 并调用 abort */
    private static final long SESSION_TTL_HOURS = CHUNK_UPLOAD_RETENTION_HOURS + 48L;

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    public MultipartUploadSession get(String uploadId) {
        String json = stringRedisTemplate.opsForValue().get(key(uploadId));
        if (json == null) {
            return null;
        }
        try {
            return objectMapper.readValue(json, MultipartUploadSession.class);
        } catch (JsonProcessingException e) {
            log.error("解析分片上传会话失败: uploadId={}", uploadId, e);
            throw new LianqingException("分片上传会话损坏，请重新发起上传");
        }
    }

    public void save(MultipartUploadSession session) {
        try {
            stringRedisTemplate.opsForValue().set(
                    key(session.getUploadId()),
                    objectMapper.writeValueAsString(session),
                    SESSION_TTL_HOURS,
                    TimeUnit.HOURS
            );
            if (session.getExpiresAt() != null && session.getCompletedAssetId() == null) {
                stringRedisTemplate.opsForZSet().add(
                        RedisConstant.MULTIPART_EXPIRY_ZSET,
                        session.getUploadId(),
                        session.getExpiresAt()
                );
            }
        } catch (JsonProcessingException e) {
            throw new LianqingException("保存分片上传会话失败");
        }
    }

    public void delete(String uploadId) {
        stringRedisTemplate.delete(key(uploadId));
        stringRedisTemplate.opsForZSet().remove(RedisConstant.MULTIPART_EXPIRY_ZSET, uploadId);
    }

    public void removeFromExpiryIndex(String uploadId) {
        stringRedisTemplate.opsForZSet().remove(RedisConstant.MULTIPART_EXPIRY_ZSET, uploadId);
    }

    public List<String> findExpired(long nowMillis, int limit) {
        Set<String> uploadIds = stringRedisTemplate.opsForZSet()
                .rangeByScore(RedisConstant.MULTIPART_EXPIRY_ZSET, 0, nowMillis, 0, limit);
        if (uploadIds == null || uploadIds.isEmpty()) {
            return Collections.emptyList();
        }
        return List.copyOf(uploadIds);
    }

    private static String key(String uploadId) {
        return RedisConstant.MULTIPART_SESSION_PREFIX + uploadId;
    }
}
