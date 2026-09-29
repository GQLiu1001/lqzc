package com.lqzc.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.lqzc.common.domain.CustomerCoupon;
import com.lqzc.common.exception.LianqingException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Commit CANCELLING before touching Redis so a failed cross-system step blocks late consumers. */
@Service
@RequiredArgsConstructor
public class CouponClaimCancellationService {
    private final CouponClaimRepository claims;
    private final CustomerCouponService coupons;

    @Transactional(rollbackFor = Exception.class)
    public CouponClaimRepository.Claim begin(String messageId) {
        CouponClaimRepository.Claim claim = claims.lock(messageId);
        if (claim == null || !("REVIEW".equals(claim.status()) || "CANCELLING".equals(claim.status()))) {
            throw new LianqingException("只有待人工处理的领取请求可以取消");
        }
        if (coupons.count(new LambdaQueryWrapper<CustomerCoupon>()
                .eq(CustomerCoupon::getSourceMessageId, messageId)) > 0) {
            throw new LianqingException("优惠券已落库，不能取消领取");
        }
        claims.markCancelling(messageId);
        return claim;
    }

    @Transactional(rollbackFor = Exception.class)
    public CouponClaimRepository.Claim beginRetry(String messageId) {
        CouponClaimRepository.Claim claim = claims.lock(messageId);
        if (claim == null || !"REVIEW".equals(claim.status())) {
            throw new LianqingException("只有待人工处理的领取请求可以重试");
        }
        if (coupons.count(new LambdaQueryWrapper<CustomerCoupon>()
                .eq(CustomerCoupon::getSourceMessageId, messageId)) > 0) {
            throw new LianqingException("优惠券已落库，无需重试");
        }
        claims.markRetrying(messageId);
        return claim;
    }
}
