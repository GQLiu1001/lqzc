package com.lqzc.service;

import com.lqzc.common.exception.RabbitPublishException;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

class ReliableRabbitPublisherTest {

    @Test
    void ackedPublishCompletesNormally() {
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        completeConfirm(rabbitTemplate, true, null);
        ReliableRabbitPublisher publisher = new ReliableRabbitPublisher(rabbitTemplate);

        assertDoesNotThrow(() -> publisher.publish(
                "exchange", "routing", "payload", "message-1", "business-1"
        ));
    }

    @Test
    void brokerNackRaisesPublishException() {
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        completeConfirm(rabbitTemplate, false, "broker rejected");
        ReliableRabbitPublisher publisher = new ReliableRabbitPublisher(rabbitTemplate);

        assertThrows(RabbitPublishException.class, () -> publisher.publish(
                "exchange", "routing", "payload", "message-2", "business-2"
        ));
    }

    @Test
    void unroutableMessageRaisesPublishException() {
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        doAnswer(invocation -> {
            CorrelationData correlationData = invocation.getArgument(4);
            Message returnedBody = MessageBuilder.withBody(new byte[0]).build();
            correlationData.setReturned(new ReturnedMessage(
                    returnedBody, 312, "NO_ROUTE", "exchange", "missing-routing"
            ));
            correlationData.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(),
                anyString(),
                any(),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
        ReliableRabbitPublisher publisher = new ReliableRabbitPublisher(rabbitTemplate);

        assertThrows(RabbitPublishException.class, () -> publisher.publish(
                "exchange", "missing-routing", "payload", "message-3", "business-3"
        ));
    }

    private void completeConfirm(RabbitTemplate rabbitTemplate, boolean ack, String reason) {
        doAnswer(invocation -> {
            CorrelationData correlationData = invocation.getArgument(4);
            correlationData.getFuture().complete(new CorrelationData.Confirm(ack, reason));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(),
                anyString(),
                any(),
                any(MessagePostProcessor.class),
                any(CorrelationData.class)
        );
    }
}
