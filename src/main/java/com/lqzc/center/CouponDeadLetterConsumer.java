package com.lqzc.center;

import com.lqzc.common.message.CouponReceiveMessage;
import com.lqzc.config.RabbitMQConfig;
import com.lqzc.service.CouponClaimRepository;
import com.rabbitmq.client.Channel;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Service;

import java.io.IOException;

/** Persist the terminal failure before removing the message from the DLQ. */
@Service
@RequiredArgsConstructor
@Slf4j
public class CouponDeadLetterConsumer {
    private final CouponClaimRepository claims;
    private final ObjectMapper json = new ObjectMapper();

    @RabbitListener(queues = RabbitMQConfig.COUPON_RECEIVE_DEAD_QUEUE,
            containerFactory = "couponDlqListenerContainerFactory")
    public void handle(Message raw, Channel channel) throws IOException {
        long deliveryTag = raw.getMessageProperties().getDeliveryTag();
        String messageId = raw.getMessageProperties().getMessageId();
        try {
            CouponReceiveMessage message = json.readValue(raw.getBody(), CouponReceiveMessage.class);
            if (message.getMessageId() == null || claims.find(message.getMessageId()) == null) {
                throw new IllegalStateException("死信消息没有对应的领券待办记录");
            }
            // The stack trace is in the original consumer logs under messageId; DLQ only carries the payload.
            claims.markReview(message.getMessageId(), "消费重试耗尽；按 messageId 查询消费者日志");
            channel.basicAck(deliveryTag, false);
        } catch (Exception e) {
            log.error("记录领券死信失败，保留在死信队列等待再次处理: messageId={}",
                    messageId, e);
            try {
                Thread.sleep(1000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            channel.basicNack(deliveryTag, false, true);
        }
    }
}
