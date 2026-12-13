# 抢券异步状态与故障恢复

## 用户看到什么

`POST /mall/coupon/receive/{templateId}` 返回 `message_id` 和 `PROCESSING`，只表示受理了请求。
前端查询 `GET /mall/coupon/receive-status/{messageId}`：`SUCCEEDED` 才是券已落库；
`INIT`、`PENDING`、`PUBLISHED` 表示处理中；`REVIEW`、`CANCELLING` 表示需要人工处理；
`CANCELLED`、`REJECTED` 表示本次领取未完成。用户端不展示数据库堆栈。

## 处理链路

1. 入口先在 MySQL `coupon_claim_request` 插入 `INIT` 意图。Redis Lua 在同一模板的 Cluster hash slot 中原子完成库存预扣、用户限领计数和消息 ID 预扣标记，随后更新 `PENDING`。
2. 生产者等待 Publisher Confirm/Return。确认后改为 `PUBLISHED`；NACK、Return、连接异常或超时均保留待发送记录。首次发送也计入 `retry_count`，最多自动尝试 5 次（首次 + 最多 4 次补发），下次补发最早在 15、30、60、120 秒后；任务每 10 秒扫描到期记录，因此实际补发可能更晚，仍按**同一个 messageId** 补发。末次仍失败或进程在末次发送期间崩溃且结果未记录，则转 `REVIEW` 停止自动补发，保留 Redis 预扣等待人工核对。超时可能实际已投递，消费者用 `source_message_id` 唯一索引幂等。
3. 消费者在事务内锁定请求记录、写入 `customer_coupon`、更新为 `SUCCEEDED`。如果管理员已开始取消或完成取消，则不发券。消费异常在事务回滚后尽力记录错误摘要；Spring Retry 最多执行三次。
4. 三次仍失败进入 `coupon.receive.dlq`。专用死信监听器先把请求更新为 `REVIEW`，再手动 ACK；MySQL 不可用时 NACK 并重新入队，因此死信不会因为状态写库失败而被确认删除。管理者在“营销管理 → 领券异常处理”查看消息 ID、错误摘要，核对日志后选择重试或取消。
   已发布超过 5 分钟仍未落库的记录也会标记为 `REVIEW`，但**不会自动重投或补偿**，因为消息可能仍在原队列中。
5. 人工重试沿用原消息 ID，并重置当前发布周期的 `retry_count`，但新一轮自动尝试仍受 5 次上限约束；取消先提交 `CANCELLING`，阻止并发消费者发券，再用幂等 Lua 补回库存及用户领取次数，最后变成 `CANCELLED`。补偿失败保留 `CANCELLING`，管理者可以再点取消，不会二次加库存。

## 部署与边界

- 首次部署先运行 `docs/sql/rabbitmq_reliability_migration.docs/sql`，再运行已含补发字段的 `docs/sql/coupon_claim_recovery_migration.docs/sql`；如果已经建过 `coupon_claim_request`，只需在部署新代码前额外运行一次 `docs/sql/coupon_claim_publish_retry_migration.docs/sql`。旧业务队列需按 `rabbitmq-reliability.md` 说明升级 DLX 参数。
- Redis key 改为 `coupon:{模板ID}:stock`、`coupon:{模板ID}:user:received:{客户ID}`，让 Lua 的多个 key 落在同一个 Redis Cluster hash slot。**切换前暂停抢券入口，排空旧消息并核对旧 Redis 预扣和 MySQL 发券记录**；不能直接带着未处理的旧预扣切换新 key，否则新库存初始化无法知道旧预扣。
- `coupon_claim_request` 在抢券入口同步写 MySQL，以换取可恢复的发布意图；这改变了原压测链路。历史“单机 1300+ QPS”不能视为本版性能，必须重新压测。
- MySQL 与 Redis、RabbitMQ 之间仍不是一个分布式事务。Redis 数据丢失、人工修改数据、确认消息与提交状态之间的极端故障，以及补偿时数据库不可用等场景仍需监控和对账；不能据此承诺绝对“零资损”。
- 已通过单元测试和前端构建，但本机没有 RabbitMQ/Redis 服务，未进行实际 Broker + Redis + MySQL 端到端故障注入测试；部署前应覆盖生产者超时、消费者连续失败、管理员重试/取消、进程崩溃恢复和 Redis Cluster 跨槽检查。
