package com.lqzc.common.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 司机配送收益流水。orderNo和messageId的唯一约束共同保证结算幂等。
 */
@Data
@TableName("driver_income_log")
public class DriverIncomeLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String orderNo;

    private Long driverId;

    private BigDecimal amount;

    private String messageId;

    private Date createTime;
}
