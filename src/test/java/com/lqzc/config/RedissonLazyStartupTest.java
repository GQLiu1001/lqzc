package com.lqzc.config;

import com.lqzc.common.props.RedisProps;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.junit.jupiter.api.Assertions.*;

class RedissonLazyStartupTest {
    @Test
    void creatingTheApplicationBeanDoesNotRequireRedisConnection() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            RedisProps props = new RedisProps();
            props.setHost("127.0.0.1");
            props.setPort(1);
            context.registerBean(RedisProps.class, () -> props);
            context.register(RedissonConfig.class);
            context.refresh();
            assertNotNull(context.getBean("redissonClient", RedissonClient.class));
            assertFalse(context.getBeanFactory().containsSingleton("redisBackedRedissonClient"));
        }
    }
}
