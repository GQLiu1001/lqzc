package com.lqzc.config;

import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.context.annotation.Lazy;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertFalse;

class RedissonLazyStartupTest {
    @Test
    void redissonClientBeanDoesNotWrapDelegateInLazyJdkProxy() throws NoSuchMethodException {
        Method factoryMethod = RedissonConfig.class.getMethod("redissonClient", RedissonClient.class);
        assertFalse(factoryMethod.getParameters()[0].isAnnotationPresent(Lazy.class),
                "RedissonClient 注入参数不能加 @Lazy，否则 JDK 代理会导致 Redisson 内部强转失败");
    }
}
