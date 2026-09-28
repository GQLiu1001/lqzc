package com.lqzc.common.exception;

/**
 * RabbitMQ消息未被Broker可靠接收或无法路由到目标队列。
 */
public class RabbitPublishException extends RuntimeException {

    public RabbitPublishException(String message) {
        super(message);
    }

    public RabbitPublishException(String message, Throwable cause) {
        super(message, cause);
    }
}
