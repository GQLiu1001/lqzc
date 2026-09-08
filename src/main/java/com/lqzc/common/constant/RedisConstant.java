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
}
