-- Existing deployments of coupon_claim_request need these columns before the updated code starts.
-- Run once after coupon_claim_recovery_migration.docs/sql; do not run on a newly created table
-- that already contains retry_count and next_retry_at.
ALTER TABLE `coupon_claim_request`
    ADD COLUMN `retry_count` INT NOT NULL DEFAULT 0 COMMENT '当前自动发布周期已尝试次数，包含首次发送' AFTER `last_error`,
    ADD COLUMN `next_retry_at` DATETIME DEFAULT NULL COMMENT '下次自动补发或耗尽检查时间' AFTER `retry_count`;

ALTER TABLE `coupon_claim_request`
    DROP INDEX `idx_coupon_claim_due`,
    ADD INDEX `idx_coupon_claim_due` (`status`, `next_retry_at`, `update_time`);
