-- Run after rabbitmq_reliability_migration.docs/sql. Deploy code only after this table exists.
CREATE TABLE IF NOT EXISTS `coupon_claim_request` (
    `message_id` VARCHAR(64) NOT NULL,
    `customer_id` BIGINT NOT NULL,
    `template_id` BIGINT NOT NULL,
    `title` VARCHAR(255) NOT NULL,
    `expire_time` DATETIME DEFAULT NULL,
    `status` VARCHAR(20) NOT NULL COMMENT 'INIT/PENDING/PUBLISHED/SUCCEEDED/REVIEW/CANCELLING/CANCELLED/REJECTED',
    `last_error` VARCHAR(500) DEFAULT NULL,
    `retry_count` INT NOT NULL DEFAULT 0 COMMENT '当前自动发布周期已尝试次数，包含首次发送',
    `next_retry_at` DATETIME DEFAULT NULL COMMENT '下次自动补发或耗尽检查时间',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`message_id`),
    KEY `idx_coupon_claim_due` (`status`, `next_retry_at`, `update_time`),
    KEY `idx_coupon_claim_customer` (`customer_id`, `template_id`, `create_time`)
) ENGINE=InnoDB COMMENT='领券受理与可靠发布记录';
