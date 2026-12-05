package com.lqzc.common.req;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

/**
 * 大文件分片断点续传初始化请求
 */
@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ChunkUploadInitReq {

    /** 原始文件名（如 slab_1200x2400_4k.png） */
    @JsonAlias("fileName")
    private String fileName;

    /** 完整文件大小（字节） */
    @JsonAlias("fileSize")
    private Long fileSize;

    /** 单个分片大小（字节，多分片时需 >= 5MB） */
    @JsonAlias("chunkSize")
    private Long chunkSize;

    /** 分片总数 */
    @JsonAlias("totalChunks")
    private Integer totalChunks;

    /** 完整文件 SHA-256 摘要（64位十六进制） */
    @JsonAlias("fileHash")
    private String fileHash;

    /** 可选关联商品ID（传入且 assetType=1 时自动绑定商品主图） */
    @JsonAlias("itemId")
    private Long itemId;

    /** 素材类型：1=商品主图/高清纹理 2=铺贴效果图 3=视频/规格手册（默认 1） */
    @JsonAlias("assetType")
    private Integer assetType;
}
