package com.lqzc.common.constant;

public class RedisConstant {


    public static final String USER_TOKEN = "login:user:";
    public static final Integer USER_TOKEN_AVATIME = 24;
    public static final String DRIVER_TOKEN = "login:delivery:";
    public static final Integer DRIVER_TOKEN_AVATIME = 24;

    public static final String DRIVER_LOCATION = "driver:locations";

    public static final String LOCK_PREFIX = "order:lock:";
    public static final Integer LOCK_WAITING_TIME = 5;
    public static final Integer LOCK_HOLDING_TIME = 10;

    public static final String ORDER_WAITING_DRIVER_MARK = "order:waiting:driver:";
    public static final Integer ORDER_TTL_MARK = 1;

    /** 商城商品的共享可售库存，itemId 使用 Redis Cluster hash tag。 */
    public static final String MALL_AVAILABLE_STOCK_PREFIX = "mall:stock:available:";
    /** 订单库存占位，和可售库存使用同一个 itemId hash tag。 */
    public static final String MALL_STOCK_HOLD_PREFIX = "order:stock:hold:";
    /** 待支付订单库存占位时长。 */
    public static final Integer MALL_STOCK_HOLD_MINUTES = 30;
    /** 库存占位到期使用的 Redisson 阻塞队列。 */
    public static final String MALL_STOCK_EXPIRE_QUEUE = "queue:mall:stock:expire";


    public static final String HOT_SALES = "hot:sales:";
    public static final String HOT_SALES_ARCHIVE = "hot:sales:archive:";

    public static final Integer BATCH_SIZE = 50;

    public static final String CART_ID = "cart:id:";

    // ==================== 分享短链与布隆过滤器 ====================
    /** 有效短链码白名单布隆过滤器（拦截随机/伪造短链，防止缓存穿透） */
    public static final String SHARE_SHORT_CODE_BLOOM = "share:bloom:active";
    /** 已撤销/失效短链码黑名单布隆过滤器 */
    public static final String SHARE_SHORT_CODE_BLACKLIST_BLOOM = "share:bloom:revoked";
    /** 短链解析详情正向缓存前缀 */
    public static final String SHARE_DETAIL_CACHE_PREFIX = "share:detail:";
    /** 短链空值/失效防穿透缓存前缀 */
    public static final String SHARE_NULL_CACHE_PREFIX = "share:null:";
    /** 短链缓存回源互斥锁前缀（防止热点短链缓存击穿） */
    public static final String SHARE_RESOLVE_LOCK_PREFIX = "share:lock:";
    /** 通用布隆过滤器回源不存在标记前缀 */
    public static final String BLOOM_NOT_FOUND_PREFIX = "bloom:not-found:";

    // ==================== 素材哈希去重与分片断点续传 ====================
    /** 相同内容哈希并发去重分布式锁前缀 */
    public static final String ASSET_HASH_LOCK_PREFIX = "asset:hash:lock:";
    /** 分片上传会话缓存前缀 */
    public static final String MULTIPART_SESSION_PREFIX = "asset:multipart:session:";
    /** 分片上传会话过期索引 ZSet */
    public static final String MULTIPART_EXPIRY_ZSET = "asset:multipart:expiry";
    /** 分片上传生命周期/合并幂等分布式锁前缀 */
    public static final String MULTIPART_COMPLETE_LOCK_PREFIX = "asset:multipart:lock:";
}
