package com.lqzc.cache.bloom;

import java.util.function.Function;

/**
 * 通用布隆过滤器客户端接口，封装白名单/黑名单布隆校验及防误判穿透二次确认逻辑。
 */
public interface BloomClient {

    /**
     * 向指定布隆过滤器添加元素。
     */
    boolean add(String bloomKey, String value);

    /**
     * 纯内存/Redis 位图快速判定，不触发数据库回源。
     * 适用于请求入口第一层 O(1) 拦截不存在的短链码。
     */
    boolean fastContains(String bloomKey, String value);

    /**
     * 结合布隆过滤器、空值防穿透标记与分布式互斥锁的单飞（Single-Flight）回源校验。
     * 当布隆判断可能存在时，仅放行单个线程回源验证，误判结果写入短期空值缓存，防止并发穿透 DB。
     */
    boolean mightContain(String bloomKey, String value, Function<String, Boolean> verifyFunction);
}
