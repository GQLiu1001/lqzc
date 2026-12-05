package com.lqzc.common.resp;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 素材上传/秒传完成响应
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class AssetUploadResp {

    private Long assetId;

    private Long storageId;

    private Long itemId;

    private String url;

    private String fileHash;

    private Long fileSize;

    private String mimeType;

    /** 是否命中 SHA-256 内容去重秒传 */
    private Boolean fastUpload;

    /** 当前底层物理对象引用计数 */
    private Integer referenceCount;
}
