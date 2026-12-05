package com.lqzc.common.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 大文件分片断点续传会话状态（持久化于 Redis）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MultipartUploadSession {

    /** 确定性会话ID（基于上传者+目标参数+完整文件SHA256计算，支持断网重连自动命中同一会话） */
    private String uploadId;

    /** 底层 S3 / Cloudflare R2 Multipart Upload ID */
    private String s3UploadId;

    /** 上传操作人ID */
    private Long uploaderId;

    /** 关联瓷砖商品ID（可选） */
    private Long itemId;

    /** 素材类型：1=主图/高清纹理 2=铺贴效果图 3=视频/手册 */
    private Integer assetType;

    /** 原始文件名 */
    private String fileName;

    /** 文件扩展名 */
    private String fileExtension;

    /** MIME 类型 */
    private String mimeType;

    /** 完整文件大小（字节） */
    private Long fileSize;

    /** 单个标准分片大小（字节） */
    private Long chunkSize;

    /** 总分片数 */
    private Integer totalChunks;

    /** 客户端声明的完整文件 SHA-256（合并后服务端流式重算校验） */
    private String fileHash;

    /** 分片合并暂存对象 Key */
    private String stagingObjectKey;

    /** 会话创建时间戳 */
    private Long createdAt;

    /** 会话过期时间戳（用于孤儿分片定时回收） */
    private Long expiresAt;

    /** 暂存对象是否已完成 S3 合并 */
    private boolean objectMerged;

    /** 已提交完成的业务素材ID（保证 complete 接口幂等重试） */
    private Long completedAssetId;
}
