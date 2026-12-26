package com.lqzc.config;

import com.lqzc.common.props.RedisProps;
import lombok.RequiredArgsConstructor;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.codec.JsonJacksonCodec;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

@RequiredArgsConstructor
@Configuration
public class RedissonConfig {

    private final RedisProps redisProps;

    @Bean(name = "redisBackedRedissonClient", destroyMethod = "shutdown")
    public RedissonClient redisBackedRedissonClient() {
        Config config = new Config();
        var single = config.useSingleServer()
                .setAddress(redisProps.getAddress())
                .setConnectTimeout(2000)
                .setTimeout(2000)
                .setRetryAttempts(1);
        if (redisProps.getPassword() != null && !redisProps.getPassword().isBlank()) {
            single.setPassword(redisProps.getPassword());
        }
        config.setCodec(new JsonJacksonCodec());
        return Redisson.create(config);
    }

    /**
     * 直接注入真实的 Redisson 实例（不能加 @Lazy JDK 代理，否则 Redisson 内部 (Redisson) 强转会触发 ClassCastException）。
     */
    @Bean(destroyMethod = "")
    @Primary
    public RedissonClient redissonClient(
            @Qualifier("redisBackedRedissonClient") RedissonClient delegate) {
        return delegate;
    }
//    @Bean
//    public RedissonClient redissonClient() {
//        Config config = new Config();
//
//        // Redis Cluster 模式
//        config.useClusterServers()
//                .addNodeAddress(
//                        "redis://localhost:7001",
//                        "redis://localhost:7002",
//                        "redis://localhost:7003",
//                        "redis://localhost:7004",
//                        "redis://localhost:7005",
//                        "redis://localhost:7006"
//                )
//                .setScanInterval(2000); // 集群节点状态扫描间隔
//
//        config.setCodec(new JsonJacksonCodec());
//
//        return Redisson.create(config);
//    }

}
