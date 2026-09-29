package com.lqzc.center;

import com.lqzc.service.CouponClaimRepository;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

import java.nio.charset.StandardCharsets;
import java.util.Date;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CouponDeadLetterConsumerTest {
    @Test
    void acknowledgesOnlyAfterFailureStatusIsSaved() throws Exception {
        CouponClaimRepository claims = mock(CouponClaimRepository.class);
        Channel channel = mock(Channel.class);
        when(claims.find("message-1")).thenReturn(new CouponClaimRepository.Claim(
                "message-1", 1L, 2L, "券", new Date(), "PUBLISHED", null, new Date(), 0, null));
        MessageProperties properties = new MessageProperties();
        properties.setMessageId("message-1");
        properties.setDeliveryTag(7L);
        Message raw = new Message("{\"messageId\":\"message-1\",\"customerId\":1,\"templateId\":2}"
                .getBytes(StandardCharsets.UTF_8), properties);

        new CouponDeadLetterConsumer(claims).handle(raw, channel);

        InOrder order = inOrder(claims, channel);
        order.verify(claims).find("message-1");
        order.verify(claims).markReview("message-1", "消费重试耗尽；按 messageId 查询消费者日志");
        order.verify(channel).basicAck(7L, false);
    }
}
