package com.lqzc.service;

import com.lqzc.common.exception.RabbitPublishException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 使用Publisher Confirm和Return校验消息是否到达交换机并成功路由。
 * 消费仍然异步执行，这里只等待Broker的投递确认。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ReliableRabbitPublisher {

    private static final long CONFIRM_TIMEOUT_SECONDS = 5L;

    private final RabbitTemplate rabbitTemplate;

    public void publish(String exchange,
                        String routingKey,
                        Object payload,
                        String messageId,
                        String businessKey) {
        CorrelationData correlationData = new CorrelationData(messageId);

        try {
            rabbitTemplate.convertAndSend(
                    exchange,
                    routingKey,
                    payload,
                    message -> {
                        message.getMessageProperties().setMessageId(messageId);
                        message.getMessageProperties().setHeader("businessKey", businessKey);
                        message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                        return message;
                    },
                    correlationData
            );

            CorrelationData.Confirm confirm = correlationData.getFuture()
                    .get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!confirm.isAck()) {
                throw new RabbitPublishException(
                        "RabbitMQ Broker拒绝消息: messageId=" + messageId + ", reason=" + confirm.getReason()
                );
            }

            ReturnedMessage returned = correlationData.getReturned();
            if (returned != null) {
                throw new RabbitPublishException(
                        "RabbitMQ消息无法路由: messageId=" + messageId
                                + ", exchange=" + returned.getExchange()
                                + ", routingKey=" + returned.getRoutingKey()
                );
            }

            log.debug("RabbitMQ消息投递确认成功: messageId={}, businessKey={}", messageId, businessKey);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RabbitPublishException("等待RabbitMQ确认时线程被中断: messageId=" + messageId, e);
        } catch (TimeoutException e) {
            throw new RabbitPublishException("等待RabbitMQ确认超时: messageId=" + messageId, e);
        } catch (RabbitPublishException e) {
            throw e;
        } catch (Exception e) {
            throw new RabbitPublishException("RabbitMQ消息发送失败: messageId=" + messageId, e);
        }
    }
}
