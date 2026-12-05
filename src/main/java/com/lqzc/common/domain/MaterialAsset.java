package com.lqzc.common.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 瓷砖高清素材业务记录表（关联商品库存与底层去重物理对象）
 *
 * @TableName material_asset
 */
@TableName(value = "material_asset")
@Data
public class MaterialAsset {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 关联瓷砖商品ID（可选，inventory_item.id） */
    private Long itemId;

    /** 关联底层物理存储ID（storage_object.id） */
    private Long storageId;

    /** 原始文件名 */
    private String originalName;

    /** 文件扩展名 */
    private String fileExtension;

    /** 素材类型：1=商品主图/高清纹理 2=铺贴效果图 3=视频/规格说明书 */
    private Integer assetType;

    /** 上传操作人ID */
    private Long uploaderId;

    /** 是否命中哈希秒传：1=秒传复用 0=实际上传 */
    private Integer fastUpload;

    /** 状态：1=有效 0=已删除 */
    private Integer status;

    private Date createTime;

    private Date updateTime;
}
