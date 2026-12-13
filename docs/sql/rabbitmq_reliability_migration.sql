-- 已有数据库执行一次；全新数据库直接使用 lqzc_db.docs/sql 即可。

ALTER TABLE `customer_coupon`
    ADD COLUMN `source_message_id` VARCHAR(64) DEFAULT NULL COMMENT '发券MQ消息ID，用于消费幂等' AFTER `obtained_channel`,
    ADD UNIQUE KEY `uniq_coupon_source_message` (`source_message_id`);

CREATE TABLE IF NOT EXISTS `driver_income_log`
(
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '收益流水ID',
    `order_no` VARCHAR(30) NOT NULL COMMENT '订单号',
    `driver_id` BIGINT NOT NULL COMMENT '司机ID',
    `amount` DECIMAL(10,2) NOT NULL COMMENT '本次配送收益',
    `message_id` VARCHAR(64) NOT NULL COMMENT 'MQ消息ID',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uniq_driver_income_order` (`order_no`),
    UNIQUE KEY `uniq_driver_income_message` (`message_id`),
    KEY `idx_driver_income_driver` (`driver_id`, `create_time`),
    CONSTRAINT `fk_driver_income_driver` FOREIGN KEY (`driver_id`) REFERENCES `driver` (`id`) ON DELETE RESTRICT,
    CONSTRAINT `fk_driver_income_order` FOREIGN KEY (`order_no`) REFERENCES `order_info` (`order_no`) ON DELETE RESTRICT
) ENGINE=InnoDB COMMENT='司机配送收益流水';
