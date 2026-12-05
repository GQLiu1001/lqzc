package com.lqzc.common.resp;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 分片断点续传初始化响应：
 * - 若 fastUpload=true，说明命中 SHA-256 内容哈希秒传，直接返回 asset，无需上传任何分片；
 * - 若 fastUpload=false，返回 uploadId 与已成功上传的 uploadedChunks（0-based），客户端仅需补传缺失分片。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ChunkUploadInitResp {

    private Boolean fastUpload;

    private String uploadId;

    private List<Integer> uploadedChunks;

    private Integer totalChunks;

    private Long chunkSize;

    private AssetUploadResp asset;
}
