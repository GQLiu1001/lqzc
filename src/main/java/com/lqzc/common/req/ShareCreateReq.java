package com.lqzc.common.req;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

/**
 * 创建商品或优惠券分享短链请求
 */
@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ShareCreateReq {

    /** 业务类型：1=商品(ITEM) 2=优惠券(COUPON) */
    @JsonAlias("bizType")
    private Integer bizType;

    /** 目标对象ID（inventory_item.id 或 coupon_template.id） */
    @JsonAlias("targetId")
    private Long targetId;

    /** 有效时长（小时），为空默认 168 小时（7 天） */
    @JsonAlias("expireHours")
    private Integer expireHours;

    /** 最大有效访问次数（可选，为空不限） */
    @JsonAlias("maxClicks")
    private Integer maxClicks;

    /** 可选访问口令（4~16 位字母数字） */
    private String passcode;
}
