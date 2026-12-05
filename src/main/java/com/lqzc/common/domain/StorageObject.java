package com.lqzc.common.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 物理存储对象表（基于 SHA-256 内容寻址去重与引用计数）
 *
 * @TableName storage_object
 */
@TableName(value = "storage_object")
@Data
public class StorageObject {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 完整文件 SHA-256 哈希值（64 位十六进制） */
    private String fileHash;

    /** 文件字节大小 */
    private Long fileSize;

    /** MIME 类型 */
    private String mimeType;

    /** 对象存储路径（如 assets/cas/ab/cd/{hash}.png） */
    private String objectKey;

    /** 公开访问 URL */
    private String publicUrl;

    /** 引用计数（多个商品/多仓库高清素材共享同一底层对象） */
    private Integer referenceCount;

    /** 状态：1=可用 0=已释放 */
    private Integer status;

    private Date createTime;

    private Date updateTime;
}
