package com.lqzc.controller;

import com.lqzc.common.Result;
import com.lqzc.service.CouponClaimRepository;
import com.lqzc.service.CouponClaimService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Protected by the existing /manager/** console interceptor. */
@RestController
@RequestMapping("/manager/coupon-failures")
@RequiredArgsConstructor
public class ManagerCouponFailureController {
    private final CouponClaimService claims;

    @GetMapping
    public Result<List<CouponClaimRepository.Claim>> list(@RequestParam(defaultValue = "50") int limit) {
        return Result.success(claims.reviewQueue(limit));
    }

    @PostMapping("/{messageId}/retry")
    public Result<Void> retry(@PathVariable String messageId) {
        claims.retry(messageId);
        return Result.success();
    }

    @PostMapping("/{messageId}/cancel")
    public Result<Void> cancel(@PathVariable String messageId) {
        claims.cancel(messageId);
        return Result.success();
    }
}
