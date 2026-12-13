# RabbitMQ 可靠性设计

## 消费失败处理

- 监听器使用 `AUTO` 确认：业务方法成功返回后由容器确认消息。
- 业务方法抛出异常时，由 Spring Retry 在当前消费者进程内最多尝试 3 次。
- 退避间隔从 1 秒开始，按 2 倍增长，最大 4 秒。
- 3 次仍失败后，`RejectAndDontRequeueRecoverer` 使用 `requeue=false` 拒绝消息。
- 原业务队列通过 `x-dead-letter-exchange` 和 `x-dead-letter-routing-key` 将消息路由到对应 DLQ。

| 业务 | 原队列 | 死信队列 |
| --- | --- | --- |
| 优惠券异步入库 | `coupon.receive.queue` | `coupon.receive.dlq` |
| 司机配送收益 | `add.money.queue` | `add.money.dlq` |

优惠券 DLQ 由专用监听器写入 `coupon_claim_request` 人工处理状态后手动 ACK，后台可审核后重试或取消；司机收益 DLQ 仍只用于隔离和人工排查，不自动重放，避免永久性错误形成循环。详见 `coupon-claim-recovery.md`。

## 消费幂等

- 优惠券消息携带 `messageId`，并写入 `customer_coupon.source_message_id`；数据库唯一索引防止重复发券。
- 司机收益消息携带 `messageId` 和 `orderNo`，`driver_income_log` 对二者分别建立唯一索引；只有首次插入收益流水后才会原子增加司机余额。

## 生产者确认

- `publisher-confirm-type=correlated` 检查消息是否到达交换机。
- `publisher-returns=true` 和 `mandatory=true` 检查消息是否成功路由到队列。
- `ReliableRabbitPublisher` 最多等待 Broker 确认 5 秒，NACK、Return 或超时都会抛出明确异常。优惠券入口另有 `coupon_claim_request` 待发送记录与后台补发；司机收益不使用这套待发送记录。
- 消息设置为持久化，并将 `messageId` 与 `businessKey` 写入消息属性，方便追踪。

## 已有环境升级

1. 先执行 `docs/sql/rabbitmq_reliability_migration.docs/sql`。
2. RabbitMQ 队列参数创建后不可原地修改。如果本地已经存在 `coupon.receive.queue` 或 `add.money.queue`，应在没有待处理消息时删除旧队列，再重启应用让 Spring 重新声明带 DLX 参数的队列。
3. 确认配置已开启 correlated confirm、returns 和 mandatory。

## 仍然保留的边界

Redis 抢券 Lua 和 RabbitMQ 发布属于两个独立系统，当前没有通过分布式事务实现“同时成功或同时失败”。优惠券已新增 MySQL 待发送记录和后台补发，但其同步写库改变了旧压测链路，且仍需 Redis 丢失等故障场景的对账；司机收益链路仍没有对应的事务性 outbox。Publisher Confirm 不能提供跨系统绝对原子性。
