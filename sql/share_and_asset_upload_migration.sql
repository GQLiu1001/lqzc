-- 增量迁移脚本：商品/优惠券分享短链模块 & 瓷砖高清素材哈希去重与分片续传模块

CREATE TABLE IF NOT EXISTS `share_link`
(
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '短链ID',
    `short_code` VARCHAR(16) NOT NULL COMMENT 'Base62短链码',
    `biz_type` TINYINT NOT NULL COMMENT '业务类型：1=商品(ITEM) 2=优惠券(COUPON)',
    `target_id` BIGINT NOT NULL COMMENT '目标ID（inventory_item.id 或 coupon_template.id）',
    `creator_type` TINYINT NOT NULL DEFAULT 1 COMMENT '创建人类型：1=C端客户 2=后台管理员',
    `creator_id` BIGINT DEFAULT NULL COMMENT '创建人ID',
    `status` TINYINT NOT NULL DEFAULT 1 COMMENT '状态：1=有效 0=已撤销/失效',
    `passcode` VARCHAR(16) DEFAULT NULL COMMENT '可选访问口令',
    `expire_time` DATETIME DEFAULT NULL COMMENT '过期时间（NULL表示长期有效）',
    `max_clicks` INT DEFAULT NULL COMMENT '最大有效访问次数（NULL表示不限）',
    `click_count` BIGINT NOT NULL DEFAULT 0 COMMENT '累计有效访问次数',
    `snapshot_title` VARCHAR(150) DEFAULT NULL COMMENT '分享标题快照',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uniq_share_short_code` (`short_code`),
    KEY `idx_share_target_status` (`biz_type`, `target_id`, `status`),
    KEY `idx_share_creator` (`creator_type`, `creator_id`, `create_time`)
) ENGINE=InnoDB COMMENT='商品与优惠券分享短链表';

CREATE TABLE IF NOT EXISTS `storage_object`
(
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '存储对象ID',
    `file_hash` CHAR(64) NOT NULL COMMENT '完整文件SHA-256摘要',
    `file_size` BIGINT NOT NULL COMMENT '文件字节大小',
    `mime_type` VARCHAR(100) NOT NULL COMMENT 'MIME类型',
    `object_key` VARCHAR(255) NOT NULL COMMENT 'R2/S3内容寻址路径',
    `public_url` VARCHAR(500) NOT NULL COMMENT '公开访问URL',
    `reference_count` INT NOT NULL DEFAULT 1 COMMENT '引用计数',
    `status` TINYINT NOT NULL DEFAULT 1 COMMENT '状态：1=可用 0=已释放',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uniq_storage_file_hash` (`file_hash`),
    KEY `idx_storage_hash_size` (`file_hash`, `file_size`, `status`)
) ENGINE=InnoDB COMMENT='物理存储对象表（SHA-256内容寻址去重与引用计数）';

CREATE TABLE IF NOT EXISTS `material_asset`
(
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '素材ID',
    `item_id` BIGINT DEFAULT NULL COMMENT '关联瓷砖商品ID（inventory_item.id）',
    `storage_id` BIGINT NOT NULL COMMENT '关联底层存储对象ID（storage_object.id）',
    `original_name` VARCHAR(255) NOT NULL COMMENT '原始文件名',
    `file_extension` VARCHAR(20) NOT NULL COMMENT '扩展名',
    `asset_type` TINYINT NOT NULL DEFAULT 1 COMMENT '素材类型：1=商品主图/高清纹理 2=铺贴效果图 3=视频/规格手册',
    `uploader_id` BIGINT DEFAULT NULL COMMENT '上传操作人ID',
    `fast_upload` TINYINT NOT NULL DEFAULT 0 COMMENT '是否命中哈希秒传：1=是 0=否',
    `status` TINYINT NOT NULL DEFAULT 1 COMMENT '状态：1=有效 0=已删除',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_material_item` (`item_id`, `asset_type`, `status`),
    KEY `idx_material_storage` (`storage_id`, `status`),
    CONSTRAINT `fk_material_storage` FOREIGN KEY (`storage_id`) REFERENCES `storage_object` (`id`) ON DELETE RESTRICT
) ENGINE=InnoDB COMMENT='瓷砖高清素材记录表';
