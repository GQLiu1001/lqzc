package com.lqzc.common.records;

import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

@Data
public class DispatchOrderFetchRecords {
    /**
     * 订单ID
     */
    private Long id;

    /**
     * 订单编号
     */
    private String orderNo;

    /**
     * 派送状态：0=待派送 1=待接单 2=派送中 3=已完成
     */
    private Integer dispatchStatus;

    /**
     * 司机ID
     */
    private Long driverId;

    /**
     * 客户手机号
     */
    private String customerPhone;

    /**
     * 派送地址
     */
    private String deliveryAddress;

    /**
     * 配送费用
     */
    private BigDecimal deliveryFee;

    /**
     * 货物重量(吨)
     */
    private BigDecimal goodsWeight;

    private Date createTime;

    /**
     * 配送备注
     */
    private String remark;
}
