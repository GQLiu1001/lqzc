package com.lqzc.service;

import com.lqzc.common.req.ChunkUploadInitReq;
import com.lqzc.common.resp.AssetUploadResp;
import com.lqzc.common.resp.ChunkUploadInitResp;
import com.lqzc.common.resp.ChunkUploadUrlResp;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 瓷砖高清素材内容哈希去重（CAS + 引用计数秒传）与大文件分片断点续传服务。
 */
public interface AssetUploadService {

    /**
     * 上传前哈希秒传预检：判断指定 SHA-256 与文件大小的物理对象是否已在存储池可用。
     */
    AssetUploadResp checkFastUpload(String fileHash, Long fileSize);

    /**
     * 单文件流式去重上传（兼容小体积主图，自动计算流式 SHA-256、魔数校验、命中秒传或 CAS 落盘）。
     */
    AssetUploadResp uploadSingleAsset(MultipartFile file, Long itemId, Integer assetType, Long uploaderId);

    /**
     * 初始化或恢复大文件分片断点续传：
     * - 命中已有物理对象时直接秒传返回；
     * - 命中未过期上传会话时查询已成功上传分片索引列表返回，实现断点续传；
     * - 否则创建新的 S3/R2 Multipart Upload 会话。
     */
    ChunkUploadInitResp initMultipartUpload(ChunkUploadInitReq req, Long uploaderId);

    /**
     * 获取指定分片的直传预签名 PUT URL。
     */
    ChunkUploadUrlResp createChunkUploadUrl(String uploadId, Integer chunkIndex, Long uploaderId);

    /**
     * 服务端代理上传单个分片（适用于内网或受 CORS 限制的管理端环境）。
     */
    String uploadChunkPart(String uploadId, Integer chunkIndex, MultipartFile chunkFile, Long uploaderId);

    /**
     * 查询当前分片上传会话已成功上传的分片序号列表（0-based）。
     */
    List<Integer> listUploadedChunks(String uploadId, Long uploaderId);

    /**
     * 完成分片合并并进行服务端权威完整性校验（分片连续性/大小校验 -> 合并 -> 魔数与流式 SHA-256 重算校验 -> 晋升至 CAS 去重池）。
     */
    AssetUploadResp completeMultipartUpload(String uploadId, Long uploaderId);

    /**
     * 取消未完成的分片上传并清理远端孤儿分片。
     */
    void abortMultipartUpload(String uploadId, Long uploaderId);

    /**
     * 删除业务素材记录并扣减底层存储引用计数；当引用计数归零时释放底层物理对象。
     */
    void deleteAsset(Long assetId, Long operatorId);

    /**
     * 扫描并回收过期的未完成分片上传会话。
     */
    int cleanupExpiredMultipartSessions(int batchSize);
}
