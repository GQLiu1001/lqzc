package com.lqzc.config;

import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.retry.RejectAndDontRequeueRecoverer;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.retry.interceptor.RetryOperationsInterceptor;

import lombok.extern.slf4j.Slf4j;

@Configuration
@Slf4j
public class RabbitMQConfig {
    public static final String DEAD_LETTER_EXCHANGE = "lqzc.dead.exchange";

    // 加钱消息
    public static final String ADD_MONEY_EXCHANGE = "add.money.exchange";
    public static final String ADD_MONEY_QUEUE = "add.money.queue";
    public static final String ADD_MONEY_ROUTING_KEY = "add.money.complete";
    public static final String ADD_MONEY_DEAD_QUEUE = "add.money.dlq";
    public static final String ADD_MONEY_DEAD_ROUTING_KEY = "add.money.dead";

    // 加钱交换机
    @Bean
    public DirectExchange addMoneyExchange() {
        return new DirectExchange(ADD_MONEY_EXCHANGE, true, false);
    }

    // 加钱队列
    @Bean
    public Queue addMoneyQueue() {
        return QueueBuilder.durable(ADD_MONEY_QUEUE)
                .deadLetterExchange(DEAD_LETTER_EXCHANGE)
                .deadLetterRoutingKey(ADD_MONEY_DEAD_ROUTING_KEY)
                .build();
    }

    // 加钱绑定
    @Bean
    public Binding addMoneyBinding(
            @Qualifier("addMoneyQueue") Queue addMoneyQueue,
            @Qualifier("addMoneyExchange") DirectExchange addMoneyExchange) {
        return BindingBuilder.bind(addMoneyQueue).to(addMoneyExchange).with(ADD_MONEY_ROUTING_KEY);
    }

    // ==================== 优惠券发放消息 ====================
    public static final String COUPON_RECEIVE_EXCHANGE = "coupon.receive.exchange";
    public static final String COUPON_RECEIVE_QUEUE = "coupon.receive.queue";
    public static final String COUPON_RECEIVE_ROUTING_KEY = "coupon.receive";
    public static final String COUPON_RECEIVE_DEAD_QUEUE = "coupon.receive.dlq";
    public static final String COUPON_RECEIVE_DEAD_ROUTING_KEY = "coupon.receive.dead";

    @Bean
    public DirectExchange couponReceiveExchange() {
        return new DirectExchange(COUPON_RECEIVE_EXCHANGE, true, false);
    }

    @Bean
    public Queue couponReceiveQueue() {
        return QueueBuilder.durable(COUPON_RECEIVE_QUEUE)
                .deadLetterExchange(DEAD_LETTER_EXCHANGE)
                .deadLetterRoutingKey(COUPON_RECEIVE_DEAD_ROUTING_KEY)
                .build();
    }

    @Bean
    public Binding couponReceiveBinding(
            @Qualifier("couponReceiveQueue") Queue couponReceiveQueue,
            @Qualifier("couponReceiveExchange") DirectExchange couponReceiveExchange) {
        return BindingBuilder.bind(couponReceiveQueue).to(couponReceiveExchange).with(COUPON_RECEIVE_ROUTING_KEY);
    }

    @Bean
    public DirectExchange deadLetterExchange() {
        return new DirectExchange(DEAD_LETTER_EXCHANGE, true, false);
    }

    @Bean
    public Queue addMoneyDeadQueue() {
        return QueueBuilder.durable(ADD_MONEY_DEAD_QUEUE).build();
    }

    @Bean
    public Binding addMoneyDeadBinding(
            @Qualifier("addMoneyDeadQueue") Queue addMoneyDeadQueue,
            @Qualifier("deadLetterExchange") DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(addMoneyDeadQueue)
                .to(deadLetterExchange)
                .with(ADD_MONEY_DEAD_ROUTING_KEY);
    }

    @Bean
    public Queue couponReceiveDeadQueue() {
        return QueueBuilder.durable(COUPON_RECEIVE_DEAD_QUEUE).build();
    }

    @Bean
    public Binding couponReceiveDeadBinding(
            @Qualifier("couponReceiveDeadQueue") Queue couponReceiveDeadQueue,
            @Qualifier("deadLetterExchange") DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(couponReceiveDeadQueue)
                .to(deadLetterExchange)
                .with(COUPON_RECEIVE_DEAD_ROUTING_KEY);
    }

    // 改状态消息
    public static final String CHANGE_STATUS_ROUTING_KEY = "change.status.complete";
    public static final String CHANGE_STATUS_EXCHANGE = "change.status.exchange";
    public static final String CHANGE_STATUS_QUEUE = "change.status.queue";

    // 改状态交换机
    @Bean
    public DirectExchange changeStatusExchange() {
        return new DirectExchange(CHANGE_STATUS_EXCHANGE, true, false);
    }

    // 改状态队列
    @Bean
    public Queue changeStatusQueue() {
        return new Queue(CHANGE_STATUS_QUEUE, true);
    }

    // 改状态绑定
    @Bean
    public Binding changeStatusBinding(
            @Qualifier("changeStatusQueue") Queue changeStatusQueue,
            @Qualifier("changeStatusExchange") DirectExchange changeStatusExchange) {
        return BindingBuilder.bind(changeStatusQueue).to(changeStatusExchange).with(CHANGE_STATUS_ROUTING_KEY);
    }

    // RabbitTemplate 配置（用于发送消息）
    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory) {
        RabbitTemplate rabbitTemplate = new RabbitTemplate(connectionFactory);
        rabbitTemplate.setMessageConverter(new Jackson2JsonMessageConverter());
        rabbitTemplate.setMandatory(true);
        rabbitTemplate.setConfirmCallback((correlationData, ack, cause) -> {
            if (!ack) {
                log.error("RabbitMQ消息未到达交换机: messageId={}, cause={}",
                        correlationData == null ? null : correlationData.getId(), cause);
            }
        });
        rabbitTemplate.setReturnsCallback(returned -> log.error(
                "RabbitMQ消息无法路由: exchange={}, routingKey={}, replyCode={}, replyText={}, messageId={}",
                returned.getExchange(),
                returned.getRoutingKey(),
                returned.getReplyCode(),
                returned.getReplyText(),
                returned.getMessage().getMessageProperties().getMessageId()
        ));
        return rabbitTemplate;
    }

    @Bean
    public Jackson2JsonMessageConverter messageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    @Bean
    public RetryOperationsInterceptor rabbitRetryInterceptor() {
        return RetryInterceptorBuilder.stateless()
                .maxAttempts(3)
                .backOffOptions(1000L, 2.0, 4000L)
                .recoverer(new RejectAndDontRequeueRecoverer(
                        "RabbitMQ消息重试3次后仍失败，拒绝并路由到死信队列"
                ))
                .build();
    }

    @Bean
    public RabbitListenerContainerFactory<?> rabbitListenerContainerFactory(
            ConnectionFactory connectionFactory,
            Jackson2JsonMessageConverter messageConverter,
            RetryOperationsInterceptor rabbitRetryInterceptor) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(messageConverter);
        // 监听方法成功返回后由容器确认；抛出异常则进入上面的有限重试。
        factory.setAcknowledgeMode(AcknowledgeMode.AUTO);
        factory.setDefaultRequeueRejected(false);
        factory.setAdviceChain(rabbitRetryInterceptor);
        return factory;
    }

    /** DLQ bookkeeping must not discard a dead message when MySQL is unavailable. */
    @Bean
    public RabbitListenerContainerFactory<?> couponDlqListenerContainerFactory(
            ConnectionFactory connectionFactory, Jackson2JsonMessageConverter messageConverter) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(messageConverter);
        factory.setAcknowledgeMode(AcknowledgeMode.MANUAL);
        factory.setPrefetchCount(1);
        factory.setConcurrentConsumers(1);
        return factory;
    }
}
