package com.lqzc.common.resp;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 单个分片直传预签名 URL 响应
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ChunkUploadUrlResp {

    private String uploadId;

    private Integer chunkIndex;

    private Integer partNumber;

    private String uploadUrl;

    private Long expiresAt;
}
