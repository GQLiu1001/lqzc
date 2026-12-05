package com.lqzc.common.resp;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 短链解析结果（包含短链元数据及商品/优惠券实时展示摘要）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ShareResolveResp {

    private String shortCode;

    /** 1=商品(ITEM) 2=优惠券(COUPON) */
    private Integer bizType;

    private Long targetId;

    private String snapshotTitle;

    private String redirectPath;

    private Long clickCount;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date expireTime;

    private SharedItemInfo itemInfo;

    private SharedCouponInfo couponInfo;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SharedItemInfo {
        private Long id;
        private String model;
        private String manufacturer;
        private String specification;
        private Integer surface;
        private Integer category;
        private BigDecimal sellingPrice;
        private Integer unitPerBox;
        private Integer availableAmount;
        private String picture;
        private String remark;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SharedCouponInfo {
        private Long id;
        private String title;
        private Integer type;
        private BigDecimal thresholdAmount;
        private BigDecimal discountAmount;
        private BigDecimal discountRate;
        private BigDecimal maxDiscount;
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
        private Date validFrom;
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
        private Date validTo;
    }
}
