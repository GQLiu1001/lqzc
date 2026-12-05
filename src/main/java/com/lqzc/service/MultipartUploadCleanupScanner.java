package com.lqzc.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定时扫描并回收超过保留窗口仍未合并的分片上传孤儿任务，释放对象存储与 Redis 资源。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MultipartUploadCleanupScanner {

    private static final int BATCH_SIZE = 50;

    private final AssetUploadService assetUploadService;

    @Scheduled(fixedDelay = 300_000L, initialDelay = 60_000L)
    public void scanAndCleanupExpiredSessions() {
        try {
            int cleaned = assetUploadService.cleanupExpiredMultipartSessions(BATCH_SIZE);
            if (cleaned > 0) {
                log.info("定时清理过期分片上传会话完成: count={}", cleaned);
            }
        } catch (RuntimeException e) {
            log.warn("定时扫描过期分片上传会话暂不可用: {}", e.getMessage());
        }
    }
}
