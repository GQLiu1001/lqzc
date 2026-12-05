# 分享短链防穿透模块与高清素材去重分片续传设计说明

## 一、商品与优惠券分享短链模块（布隆过滤器 + 多级缓存失效控制）

### 1. 业务场景与痛点
C 端商城与后台运营支持将**瓷砖商品 (`biz_type=1`)** 与**优惠券活动 (`biz_type=2`)** 生成 8 位 Base62 短链（`/s/{shortCode}`），用于微信社群裂变、工长推单及短信推广，并支持通过优惠券短链一键领券。
短链入口属于公开免登录高频读接口，直接暴露在公网下易面临：
1. **缓存穿透**：爬虫或恶意流量遍历随机 `shortCode`，常规缓存无法命中，直接打穿 MySQL。
2. **布隆过滤器不支持删除导致的失效难题**：用户主动取消分享、后台下架优惠券、删除商品或达到最大访问次数上限时，位图无法回退清零。
3. **热点短链缓存击穿与批量过期雪崩**：群发推广短链瞬时涌入或同一批次活动短链同时到期。

### 2. 核心链路与失效控制设计
- **入口快速格式过滤**：非 6~16 位 Base62 字符串在内存直接拒绝，零 Redis/MySQL 开销。
- **第一层：白名单布隆过滤器 (`share:bloom:active`)**：
  - 基于 Redisson `RBloomFilter`（预估容量 `1,000,000`，误判率 `0.001`），服务首次访问时按需懒加载有效短链完成冷启动预热。
  - 利用布隆过滤器**“判定不存在则 100% 不存在”**的特性，在 O(1) 位运算阶段拦截绝大部分伪造/随机短链。
- **第二层：空值与主动失效负缓存 (`share:null:{shortCode}`)**：
  - **承接 0.1% 布隆误判**：当回源 MySQL 发现记录不存在（属于白名单布隆极低概率误判），写入 `NOT_FOUND` 短期空值标记（TTL 2 分钟），阻断同一误判码的重复穿透。
  - **承接主动撤销/联动下架**：由于布隆过滤器不支持元素删除，短链被撤销、达到 `max_clicks`、或关联优惠券下架（`CouponTemplateServiceImpl.changeTemplateStatus`）/ 商品删除（`InventoryController.itemsDelete`）时：
    1. 数据库状态置 `status=0`；
    2. 立即淘汰正向详情缓存 `share:detail:{shortCode}`；
    3. 写入 `share:null:{shortCode}=REVOKED` 负缓存（30 分钟 + 随机抖动）并记录 `share:bloom:revoked`。
    > 为什么不单独用黑名单布隆直接拦截？因为黑名单布隆若存在 0.1% 误判，有极小概率误伤正常短链；采用“白名单布隆拦截不存在 + 正向缓存淘汰 + 精确负缓存标记 `REVOKED`”既防穿透又保证 **0 误伤**。
- **第三层：正向详情缓存 (`share:detail:{shortCode}`) + 分布式互斥锁 (`share:lock:{shortCode}`)**：
  - 正向缓存 TTL 取 `min(30min + 随机0~5min抖动, 距离业务expireTime剩余毫秒数)`；优惠券分享短链创建时自动将 `expire_time` 截断对齐至 `coupon_template.valid_to`，杜绝短链存活期超过活动有效期。
  - 缓存未命中时使用 Redisson `RLock` Double-Check 单飞（Single-Flight）回源，仅放行单线程查询 MySQL。

---

## 二、瓷砖高清素材内容哈希去重与大文件分片断点续传

### 1. 业务场景与痛点
瓷砖商城存在大量岩板 4K 连纹高清大图、铺贴实景渲染图、施工安装视频与检测报告 PDF（单文件常达数十 MB 至数百 MB），且同一型号瓷砖常分布在 1~5 号多个仓库重复建档上传：
1. **重复存储浪费对象存储空间与带宽**：不同仓管重复上传同一厂家的高清纹理原图，旧版按 `UUID` 随机命名重复落盘 Cloudflare R2。
2. **大文件单流直传慢且易中断重传**：高清素材经应用服务器中转耗时长，弱网抖动即前功尽弃。

### 2. 内容哈希寻址去重（CAS + 引用计数）
- **物理与逻辑解耦**：拆分为物理对象表 `storage_object`（`file_hash` 唯一索引，`assets/cas/{h0..2}/{h2..4}/{sha256}.{ext}` 内容寻址，`reference_count` 引用计数）与业务素材表 `material_asset`。
- **并发安全秒传复用**：
  - 通过 Redisson 细粒度哈希锁 `asset:hash:lock:{fileHash}` 包裹 `TransactionTemplate`（确保**数据库事务提交先于分布式锁释放**，消除并发下重复入库竞态）。
  - 命中存活物理对象且 R2 对象存在时，直接原子递增 `reference_count` 并写入 `material_asset(fast_upload=1)`，毫秒级完成秒传并自动回填 `inventory_item.picture`。
- **引用计数安全回收**：删除业务素材时原子递减 `reference_count`，仅当 `reference_count` 归零时物理删除 R2 对象，避免误删其他仓库正在共用的商品主图。

### 3. 大文件分片断点续传与权威完整性校验
- **确定性会话恢复 (`uploadId`)**：基于 `SHA256(uploaderId:itemId:assetType:fileName:fileSize:chunkSize:totalChunks:fileHash)` 生成确定性 `uploadId`，断网或刷新页面后再次调用 `/upload/multipart/init` 自动命中同一 Redis 会话，并实时调用 S3/R2 `listParts` 校验每片大小后返回已成功落盘的 `uploaded_chunks`（0-based），前端仅需续传缺失分片。
- **客户端直传预签名 URL**：通过 `/upload/multipart/{uploadId}/part-url` 签发 15 分钟有效期的 S3 `PUT` 预签名地址，高清分片由浏览器并发直传 Cloudflare R2，解放应用服务器带宽；同时保留服务端代理上传分片接口兜底内网受限环境。
- **服务端权威校验防伪造污染**：`/upload/multipart/{uploadId}/complete` 合并暂存对象后，服务端不盲信客户端上报的 `fileHash`，而是单次流式读取合并对象同时完成**文件头魔数（Magic Bytes）校验**与**完整文件流式 SHA-256 重算比对**，校验一致后才复制晋升至 `assets/cas/...` 去重池并清理暂存对象。
- **孤儿分片自动回收**：会话写入时同步注册至 Redis ZSet `asset:multipart:expiry`，后台 `MultipartUploadCleanupScanner` 每 5 分钟扫描超时未合并会话，自动调用 `abortMultipartUpload` 回收远端孤儿分片。
