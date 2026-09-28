package com.lqzc.common.message;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.UUID;

/**
 * 司机配送收益结算消息。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DriverIncomeMessage implements Serializable {

    private static final long serialVersionUID = 1L;

    private String messageId;
    private String businessKey;
    private String orderNo;
    private Long timestamp;

    public DriverIncomeMessage(String orderNo) {
        this.messageId = UUID.randomUUID().toString();
        this.businessKey = "driver-income:" + orderNo;
        this.orderNo = orderNo;
        this.timestamp = System.currentTimeMillis();
    }
}
