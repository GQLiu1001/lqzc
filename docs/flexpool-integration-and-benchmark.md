# FlexPool 动态线程池接入与性能压力测试文档

## 一、如何正确引入本地 Starter（不要手动拷贝 `target/*.jar`）

本地开发自研 Starter 时，直接安装到本机 Maven 仓库（`~/.m2/repository`）即可，业务项目按标准坐标引入：

```bash
# 1. 在 flexpool 目录打包并安装到本地 ~/.m2 仓库
cd /Users/rabbittank1001/IdeaProjects/flexpool
mvn install -DskipTests
```

```xml
<!-- 2. 在 lqzc/pom.xml 中声明标准依赖 -->
<dependency>
    <groupId>com.flexpool</groupId>
    <artifactId>flexpool-spring-boot-starter</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
```

> 每次修改 `flexpool` 源码后，只需重新在 `flexpool` 执行一次 `mvn install -DskipTests`，再到 `lqzc` 刷新 Maven 依赖即可生效。

---

## 二、新机器一键联调与功能验收清单

### 1. 启动本地中间件（复用本机 MySQL）

```bash
cd /Users/rabbittank1001/IdeaProjects/lqzc
docker compose up -d          # 启动 Redis (6379) + RabbitMQ (5672 / 15672)
docker compose ps             # 确认均为 healthy
```

### 2. 启动 `LqzcApplication`（端口 `8001`）

启动日志中应出现：
1. `FLEXPOOL` 渐变方块启动 Banner；
2. `[FlexPool Web] Bound Tomcat thread pool executor: org.apache.tomcat.util.threads.ThreadPoolExecutor`。

### 3. 打开内置可视化控制台验收

浏览器访问：`http://localhost:8001/flexpool/index.html`

- **检查 1（运行态展示）**：页面顶部 KPI 正常显示，下方同时看到 `Tomcat Web ThreadPool` 与业务池 `lqzc-biz-pool`。
- **检查 2（单池热调参）**：点击 `lqzc-biz-pool` 的「调参」，修改 `corePoolSize` / `maximumPoolSize` / `queueCapacity` / `rejectedHandler` → 控制台日志打印 `Refreshed thread pool [lqzc-biz-pool]: ...`，页面 3 秒内自动同步新值。
- **检查 3（Tomcat 热调参）**：点击 `Tomcat Web ThreadPool` 的「调参」，修改线程数 → 控制台打印 `[Tomcat] Changed web thread pool: ...`。
- **检查 4（YAML 一对多事件广播）**：点击顶部「YAML 批量热刷」，粘贴包含 `flexpool.web` 与 `flexpool.executors` 的配置 → 业务池与 Tomcat 池同时刷新。
- **检查 5（优雅停机）**：停止 `LqzcApplication`，观察日志打印 `Before shutting down ExecutorService [lqzc-biz-pool]` 与 `has been gracefully shutdown`。

---

## 三、性能压力测试方案（对比原生 `ThreadPoolExecutor` 与 `FlexPool`）

### 1. 测试目标
验证 `FlexPool` 增加的**定时监控（30s）、阈值告警巡检（5s）与拒绝计数静态包装**是否对高并发任务吞吐（TPS）与平均延迟造成可感知损耗。

### 2. 对照组配置（保持参数 100% 一致）

| 参数 | 对照组（原生 `ThreadPoolExecutor`） | 实验组（`FlexPool` 动态线程池） |
| :--- | :--- | :--- |
| `corePoolSize` / `maximumPoolSize` | `40` / `40` | `40` / `40` |
| 阻塞队列与容量 | `ResizableCapacityLinkedBlockingQueue(100000)` | `ResizableCapacityLinkedBlockingQueue(100000)` |
| 拒绝策略 | `CallerRunsPolicy` | `CallerRunsPolicy`（带静态计数包装） |
| 后台增强 | 无 | 告警巡检（5s）+ 定时监控（30s） |

### 3. 测试流程与三档负载设计

每档负载均严格遵循：**Warm-up 预热 1000 任务 → 静置 3s → 测对照组 → 静置 5s → 测实验组 → 计算耗时/TPS/延迟差异**。

| 负载档位 | 总任务数 (`taskCount`) | 并发提交线程 (`concurrency`) | 单任务模拟耗时 (`taskDuration`) | 压测重点 |
| :--- | :--- | :--- | :--- | :--- |
| **轻负载** | `1,000` | `10` | `100 ms` | 基础调度延迟 |
| **中负载** | `50,000` | `50` | `50 ms` | 持续队列堆积 + 多次 5s 告警巡检 |
| **高负载** | `100,000` | `100` | `10 ms` | 高频入队/出队竞争 + 高 TPS 吞吐 |

### 4. 压测结果记录表（换新机器重跑后填入实测值）

> 评估标准：TPS 下降 `< 5%` 为性能损耗可忽略；`5%~10%` 为可接受；`> 10%` 需排查优化。

| 负载档位 | 指标 | 原生线程池（基线） | FlexPool 动态线程池 | 差异百分比 | 结论 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **轻负载** | 总耗时 (ms) | _(待测)_ | _(待测)_ | — | |
| | TPS (req/s) | _(待测)_ | _(待测)_ | — | |
| | 平均延迟 (ms) | _(待测)_ | _(待测)_ | — | |
| **中负载** | 总耗时 (ms) | _(待测)_ | _(待测)_ | — | |
| | TPS (req/s) | _(待测)_ | _(待测)_ | — | |
| | 平均延迟 (ms) | _(待测)_ | _(待测)_ | — | |
| **高负载** | 总耗时 (ms) | _(待测)_ | _(待测)_ | — | |
| | TPS (req/s) | _(待测)_ | _(待测)_ | — | |
| | 平均延迟 (ms) | _(待测)_ | _(待测)_ | — | |

### 5. 同时保留的抢券高并发压测基线（参考）
- 抢券限流 + Redis 预扣 + Lua 原子脚本 + RabbitMQ 异步发券压测参考基线：单机 `2100` 并发，峰值 QPS `1300+`，零超发、零业务错误（可在新机器使用 JMeter 复测验证并更新至上表）。
