package com.lqzc.controller;

import com.alibaba.csp.sentinel.annotation.SentinelResource;
import com.alibaba.csp.sentinel.slots.block.BlockException;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeException;
import com.alibaba.csp.sentinel.slots.block.flow.param.ParamFlowException;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.lqzc.common.Result;
import com.lqzc.common.domain.CouponTemplate;
import com.lqzc.common.domain.CustomerCoupon;
import com.lqzc.common.exception.LianqingException;
import com.lqzc.common.resp.CouponMarketResp;
import com.lqzc.common.resp.MyCouponResp;
import com.lqzc.config.CouponSentinelConfig;
import com.lqzc.service.CouponTemplateService;
import com.lqzc.service.CustomerCouponService;
import com.lqzc.utils.UserContextHolder;
import com.lqzc.service.CouponClaimService;
import com.lqzc.service.CouponClaimRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.web.bind.annotation.*;

import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * C端优惠券控制器
 * <p>
 * 提供领券中心、抢券、我的优惠券等功能
 * 抢券使用Redis+Lua脚本防止超发
 * </p>
 */
@Tag(name = "C端-优惠券")
@RestController
@RequestMapping("/mall/coupon")
@RequiredArgsConstructor
@Slf4j
public class MallCouponController {

    private final CouponTemplateService couponTemplateService;
    private final CustomerCouponService customerCouponService;
    private final StringRedisTemplate stringRedisTemplate;
    private final CouponClaimService couponClaimService;
    private final CouponClaimRepository couponClaims;

    @Operation(summary = "领券中心列表", description = "获取当前可领取的优惠券模板")
    @GetMapping("/market")
    public Result<List<CouponMarketResp>> market() {
        Long customerId = UserContextHolder.getCustomerId();
        
        // 查询启用且在有效期内的优惠券模板
        Date now = new Date();
        LambdaQueryWrapper<CouponTemplate> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(CouponTemplate::getStatus, 1)
                .le(CouponTemplate::getValidFrom, now)
                .ge(CouponTemplate::getValidTo, now);
        List<CouponTemplate> templates = couponTemplateService.list(queryWrapper);
        
        // 查询用户已领取的优惠券
        Set<Long> receivedTemplateIds = new HashSet<>();
        if (customerId != null) {
            LambdaQueryWrapper<CustomerCoupon> couponQuery = new LambdaQueryWrapper<>();
            couponQuery.eq(CustomerCoupon::getCustomerId, customerId);
            List<CustomerCoupon> myCoupons = customerCouponService.list(couponQuery);
            receivedTemplateIds = myCoupons.stream()
                    .map(CustomerCoupon::getTemplateId)
                    .collect(Collectors.toSet());
        }
        
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd");
        Set<Long> finalReceivedTemplateIds = receivedTemplateIds;
        
        List<CouponMarketResp> respList = templates.stream().map(template -> {
            CouponMarketResp resp = new CouponMarketResp();
            resp.setId(template.getId());
            resp.setTitle(template.getTitle());
            resp.setType(template.getType());
            resp.setThresholdAmount(template.getThresholdAmount());
            resp.setDiscountAmount(template.getDiscountAmount());
            resp.setDiscountRate(template.getDiscountRate());
            resp.setMaxDiscount(template.getMaxDiscount());
            resp.setValidFrom(template.getValidFrom() != null ? sdf.format(template.getValidFrom()) : null);
            resp.setValidTo(template.getValidTo() != null ? sdf.format(template.getValidTo()) : null);
            resp.setIsReceived(finalReceivedTemplateIds.contains(template.getId()));
            return resp;
        }).collect(Collectors.toList());
        
        return Result.success(respList);
    }

    @Operation(summary = "领取优惠券", description = "抢券接口，使用Redis+Lua防止超发")
    @PostMapping("/receive/{templateId}")
    @SentinelResource(
            value = CouponSentinelConfig.COUPON_RECEIVE_RESOURCE,
            blockHandler = "handleReceiveBlock",
            fallback = "handleReceiveFallback",
            exceptionsToIgnore = {LianqingException.class}
    )
    public Result<Map<String, String>> receive(@Parameter(description = "模板ID") @PathVariable Long templateId) {
        Long customerId = UserContextHolder.getCustomerId();
        
        // 1. 查询优惠券模板
        CouponTemplate template = couponTemplateService.getById(templateId);
        if (template == null) {
            throw new LianqingException("优惠券不存在");
        }
        if (template.getStatus() != 1) {
            throw new LianqingException("优惠券已下架");
        }
        
        Date now = new Date();
        if (template.getValidFrom() != null && now.before(template.getValidFrom())) {
            throw new LianqingException("活动尚未开始");
        }
        if (template.getValidTo() != null && now.after(template.getValidTo())) {
            throw new LianqingException("活动已结束");
        }
        
        // 2. 初始化Redis库存（如果不存在）
        // 检查并初始化库存到Redis
        initCouponStock(templateId, template);

        // 先写待发送记录，再由 Lua 原子预扣；MQ 失败时后台可使用同一个消息ID补发。
        var message = couponClaimService.accept(customerId, templateId, template.getTitle(),
                template.getValidTo(), template.getPerUserLimit() == null ? 1 : template.getPerUserLimit());
        return new Result<>(200, "领取申请已受理，正在发券",
                Map.of("message_id", message.getMessageId(), "status", "PROCESSING"));
    }

    @GetMapping("/receive-status/{messageId}")
    public Result<Map<String, String>> receiveStatus(@PathVariable String messageId) {
        String status = couponClaimService.status(messageId, UserContextHolder.getCustomerId());
        return Result.success(Map.of("message_id", messageId, "status", status));
    }

    @Operation(summary = "我的优惠券", description = "查询当前用户的优惠券列表")
    @GetMapping("/my-coupons")
    public Result<List<MyCouponResp>> myCoupons(
            @Parameter(description = "状态：0未使用 1已使用 2已过期 3已作废") @RequestParam(required = false) Integer status) {
        Long customerId = UserContextHolder.getCustomerId();
        
        // 查询用户优惠券
        LambdaQueryWrapper<CustomerCoupon> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(CustomerCoupon::getCustomerId, customerId);
        if (status != null) {
            queryWrapper.eq(CustomerCoupon::getStatus, status);
        }
        queryWrapper.orderByDesc(CustomerCoupon::getCreateTime);
        List<CustomerCoupon> coupons = customerCouponService.list(queryWrapper);
        
        // 获取模板信息
        Set<Long> templateIds = coupons.stream()
                .map(CustomerCoupon::getTemplateId)
                .collect(Collectors.toSet());
        
        Map<Long, CouponTemplate> templateMap = new HashMap<>();
        if (!templateIds.isEmpty()) {
            List<CouponTemplate> templates = couponTemplateService.listByIds(templateIds);
            templateMap = templates.stream()
                    .collect(Collectors.toMap(CouponTemplate::getId, t -> t));
        }
        
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'");
        Map<Long, CouponTemplate> finalTemplateMap = templateMap;
        
        List<MyCouponResp> respList = coupons.stream().map(coupon -> {
            MyCouponResp resp = new MyCouponResp();
            resp.setId(coupon.getId());
            resp.setTemplateId(coupon.getTemplateId());
            resp.setCode(coupon.getCode());
            resp.setStatus(coupon.getStatus());
            resp.setExpireTime(coupon.getExpireTime() != null ? sdf.format(coupon.getExpireTime()) : null);
            
            CouponTemplate template = finalTemplateMap.get(coupon.getTemplateId());
            if (template != null) {
                resp.setTitle(template.getTitle());
                resp.setType(template.getType());
                resp.setThresholdAmount(template.getThresholdAmount());
                resp.setDiscountAmount(template.getDiscountAmount());
                resp.setDiscountRate(template.getDiscountRate());
            }
            return resp;
        }).collect(Collectors.toList());
        
        return Result.success(respList);
    }

    /**
     * 初始化优惠券库存到Redis（使用SETNX原子操作，避免重复初始化）
     */
    private void initCouponStock(Long templateId, CouponTemplate template) {
        String stockKey = CouponClaimService.stockKey(templateId);
        String lockKey = "coupon:{" + templateId + "}:init:lock";
        
        // 先快速检查库存key是否存在（大部分请求直接返回）
        String existingStock = stringRedisTemplate.opsForValue().get(stockKey);
        if (existingStock != null) {
            return; // 已初始化，直接返回
        }
        
        // 使用SETNX获取初始化锁，只有一个线程能初始化
        String lockToken = UUID.randomUUID().toString();
        Boolean locked = stringRedisTemplate.opsForValue().setIfAbsent(lockKey, lockToken, 10, TimeUnit.SECONDS);
        if (Boolean.TRUE.equals(locked)) {
            try {
                // 双重检查
                if (stringRedisTemplate.opsForValue().get(stockKey) != null) {
                    return;
                }
                
                // 计算剩余库存
                long receivedCount = customerCouponService.count(
                        new LambdaQueryWrapper<CustomerCoupon>()
                                .eq(CustomerCoupon::getTemplateId, templateId)
                );
                long outstanding = couponClaims.outstandingCount(templateId);
                long remainStock = Math.max(0,
                        (template.getTotalIssued() == null ? 0 : template.getTotalIssued()) - receivedCount - outstanding);
                
                // 设置库存
                // No TTL while an activity is open: expiring the stock key could reinitialize it
                // from DB while accepted but not yet persisted claims are still in flight.
                stringRedisTemplate.opsForValue().set(stockKey, String.valueOf(remainStock));
                log.info("初始化优惠券库存到Redis: templateId={}, remainStock={}", templateId, remainStock);
            } finally {
                stringRedisTemplate.execute(new DefaultRedisScript<>(
                                "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
                                Long.class),
                        Collections.singletonList(lockKey), lockToken);
            }
        }
        // Other requests must not continue to reserve against an absent stock key.
        else {
            for (int attempt = 0; attempt < 240; attempt++) {
                if (stringRedisTemplate.hasKey(stockKey)) {
                    return;
                }
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new LianqingException("库存初始化被中断，请稍后重试");
                }
            }
            throw new LianqingException("库存初始化超时，请稍后重试");
        }
    }

    /**
     * Sentinel限流/熔断处理
     */
    public Result<Map<String, String>> handleReceiveBlock(Long templateId, BlockException e) {
        Long customerId = UserContextHolder.getCustomerId();
        log.warn("抢券请求被Sentinel拦截: templateId={}, customerId={}, blockType={}",
                templateId, customerId, e.getClass().getSimpleName());

        if (e instanceof DegradeException) {
            return Result.fail(503, "抢券通道暂时繁忙，请稍后再试", null);
        }
        if (e instanceof ParamFlowException) {
            return Result.fail(429, "当前优惠券太火爆了，请稍后再试", null);
        }
        return Result.fail(429, "请求过于频繁，请稍后再试", null);
    }

    /**
     * Sentinel异常降级处理
     */
    public Result<Map<String, String>> handleReceiveFallback(Long templateId, Throwable throwable) {
        Long customerId = UserContextHolder.getCustomerId();
        log.error("抢券接口触发异常降级: templateId={}, customerId={}, error={}",
                templateId, customerId, throwable.getMessage(), throwable);
        return Result.fail(500, "系统繁忙，请稍后重试", null);
    }

}
