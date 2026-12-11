package com.lqzc.config;

import com.flexpool.config.annotation.DynamicThreadPool;
import com.flexpool.core.toolkit.FlexThreadPoolBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Configuration
public class ThreadPoolConfig {

    @Bean
    @Primary
    @DynamicThreadPool
    public ThreadPoolExecutor threadPoolExecutor() {
        int processors = Runtime.getRuntime().availableProcessors();

        // 业务主线程池：保持原 Bean 名与 ThreadPoolExecutor 返回类型不变，交由 FlexPool 自动接管热调参、队列扩缩容、告警与优雅停机
        return FlexThreadPoolBuilder.builder()
                .dynamicPool()
                .threadPoolId("lqzc-biz-pool")
                .corePoolSize(processors * 2)
                .maximumPoolSize(processors * 4)
                .keepAliveTime(60L)
                .queueCapacity(1000)
                .rejectedHandler(new ThreadPoolExecutor.AbortPolicy())
                .awaitTerminationMillis(30_000L)
                .build();
    }

    /**
     * 保留原始原生 JDK 线程池（不加 @DynamicThreadPool，不被 FlexPool 接管），
     * 专供后续压测与 FlexPool（lqzc-biz-pool）做同参数 A/B 性能对比。
     */
    @Bean("legacyThreadPoolExecutor")
    public ThreadPoolExecutor legacyThreadPoolExecutor() {
        int processors = Runtime.getRuntime().availableProcessors();

        return new ThreadPoolExecutor(
                processors * 2,               // corePoolSize (e.g., 16): 保持不变，平时用这些线程处理
                processors * 4,               // maximumPoolSize (e.g., 32): 提供2倍的弹性空间应对峰值
                60,                           // keepAliveTime
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(1000),  // workQueue
                Executors.defaultThreadFactory(),
                new ThreadPoolExecutor.AbortPolicy());
    }

}
