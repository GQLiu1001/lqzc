package com.lqzc.common.enums;

import lombok.Getter;

/**
 * 分享短链业务类型枚举
 */
@Getter
public enum ShareBizType {

    ITEM(1, "ITEM", "商品分享"),
    COUPON(2, "COUPON", "优惠券分享");

    private final int code;
    private final String key;
    private final String description;

    ShareBizType(int code, String key, String description) {
        this.code = code;
        this.key = key;
        this.description = description;
    }

    public static ShareBizType fromCode(Integer code) {
        if (code == null) {
            return null;
        }
        for (ShareBizType value : values()) {
            if (value.code == code) {
                return value;
            }
        }
        return null;
    }
}
