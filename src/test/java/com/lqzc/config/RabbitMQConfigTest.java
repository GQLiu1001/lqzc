package com.lqzc.config;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Queue;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RabbitMQConfigTest {

    private final RabbitMQConfig config = new RabbitMQConfig();

    @Test
    void businessQueuesRouteRejectedMessagesToTheirDeadLetterQueues() {
        Queue couponQueue = config.couponReceiveQueue();
        Queue incomeQueue = config.addMoneyQueue();

        assertEquals(RabbitMQConfig.DEAD_LETTER_EXCHANGE,
                couponQueue.getArguments().get("x-dead-letter-exchange"));
        assertEquals(RabbitMQConfig.COUPON_RECEIVE_DEAD_ROUTING_KEY,
                couponQueue.getArguments().get("x-dead-letter-routing-key"));
        assertEquals(RabbitMQConfig.DEAD_LETTER_EXCHANGE,
                incomeQueue.getArguments().get("x-dead-letter-exchange"));
        assertEquals(RabbitMQConfig.ADD_MONEY_DEAD_ROUTING_KEY,
                incomeQueue.getArguments().get("x-dead-letter-routing-key"));
    }
}
