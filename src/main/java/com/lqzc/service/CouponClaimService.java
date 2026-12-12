package com.lqzc.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.lqzc.common.domain.CustomerCoupon;
import com.lqzc.common.exception.LianqingException;
import com.lqzc.common.message.CouponReceiveMessage;
import com.lqzc.config.RabbitMQConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * A DB intent is written before the Redis reservation. A repeatable reservation marker lets
 * the outbox recover when the JVM dies between the Lua script and RabbitMQ publication.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CouponClaimService {
    private static final int MAX_PUBLISH_ATTEMPTS = 5;
    private static final DefaultRedisScript<Long> RESERVE = new DefaultRedisScript<>("""
            local previous = redis.call('get', KEYS[3])
            if previous == ARGV[2] then return 2 end
            if previous then return -2 end
            local stock = tonumber(redis.call('get', KEYS[1]) or 0)
            if stock <= 0 then return 0 end
            local received = tonumber(redis.call('get', KEYS[2]) or 0)
            if received >= tonumber(ARGV[1]) then return -1 end
            redis.call('decr', KEYS[1])
            redis.call('incr', KEYS[2])
            redis.call('set', KEYS[3], ARGV[2])
            return 1
            """, Long.class);

    private static final DefaultRedisScript<Long> COMPENSATE = new DefaultRedisScript<>("""
            local marker = redis.call('get', KEYS[3])
            if marker == 'CANCELLED' then return 1 end
            if marker ~= ARGV[1] then return 0 end
            redis.call('incr', KEYS[1])
            local received = tonumber(redis.call('get', KEYS[2]) or 0)
            if received > 0 then redis.call('decr', KEYS[2]) end
            redis.call('set', KEYS[3], 'CANCELLED', 'EX', 2592000)
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final CouponClaimRepository claims;
    private final CustomerCouponService customerCouponService;
    private final CouponClaimCancellationService cancellation;
    private final ReliableRabbitPublisher publisher;

    public static String stockKey(Long templateId) {
        return "coupon:{" + templateId + "}:stock";
    }

    public static String userKey(Long templateId, Long customerId) {
        return "coupon:{" + templateId + "}:user:received:" + customerId;
    }

    public static String markerKey(Long templateId, String messageId) {
        return "coupon:{" + templateId + "}:claim:" + messageId;
    }

    public CouponReceiveMessage accept(Long customerId, Long templateId, String title,
                                       java.util.Date expireTime, int perUserLimit) {
        CouponReceiveMessage message = new CouponReceiveMessage(customerId, templateId, title, expireTime);
        // 1. 只读 Redis 前置预检：挡掉绝大多数「已抢光/已超限」的必然失败请求，避免无效写库（写放大）。
        //    预检只做过滤、不扣库存；下面的 DB-first + Lua 仍然是唯一权威，不破坏零超发与可恢复性。
        precheck(templateId, customerId, perUserLimit, message.getMessageId());

        // 2. On a new Redis key (including after a cache rebuild), include already-issued and
        //    outstanding claims so a returning customer cannot exceed the per-user limit.
        long issued = customerCouponService.count(new LambdaQueryWrapper<CustomerCoupon>()
                .eq(CustomerCoupon::getTemplateId, templateId)
                .eq(CustomerCoupon::getCustomerId, customerId));
        long outstanding = claims.outstandingCount(templateId, customerId);
        redis.opsForValue().setIfAbsent(userKey(templateId, customerId), String.valueOf(issued + outstanding));

        // 3. The durable intent precedes the Redis mutation. INIT rows can be reconciled after a crash.
        claims.create(message);
        Long reserved = redis.execute(RESERVE,
                List.of(stockKey(templateId), userKey(templateId, customerId), markerKey(templateId, message.getMessageId())),
                String.valueOf(perUserLimit), message.getMessageId());
        if (reserved == null || reserved != 1L) {
            String reason = reserved != null && reserved == -1L ? "已达领取上限" : "优惠券已被抢光";
            claims.markRejected(message.getMessageId(), reason);
            throw new LianqingException(reason);
        }
        claims.markReserved(message.getMessageId());
        publish(message, 0);
        return message;
    }

    /**
     * 便宜的前置只读过滤：拦截库存已归零或用户已达限领的请求，失败路径零 DB 读写。
     * Redis 异常时放行交给 Lua 权威判定（fail-closed，不会误发券）。
     */
    private void precheck(Long templateId, Long customerId, int perUserLimit, String messageId) {
        try {
            String stock = redis.opsForValue().get(stockKey(templateId));
            if (stock != null) {
                long remaining = Long.parseLong(stock);
                if (remaining <= 0) {
                    throw new LianqingException("优惠券已被抢光");
                }
                // 同一个 messageId 已有预扣标记说明是重试/恢复，直接放行交给 Lua 处理
                String marker = redis.opsForValue().get(markerKey(templateId, messageId));
                if (marker == null) {
                    String received = redis.opsForValue().get(userKey(templateId, customerId));
                    if (received != null && Long.parseLong(received) >= perUserLimit) {
                        throw new LianqingException("已达领取上限");
                    }
                }
            }
        } catch (LianqingException business) {
            throw business;
        } catch (RuntimeException redisDown) {
            log.warn("抢券预检查询 Redis 失败，交给 Lua 判定: templateId={}", templateId);
        }
    }

    private void publish(CouponReceiveMessage message, int previousAttempts) {
        // The last attempt only needs a short recovery deadline if the JVM dies before recording its result.
        int delaySeconds = previousAttempts >= MAX_PUBLISH_ATTEMPTS - 1
                ? 15 : 15 << previousAttempts;
        if (!claims.startPublishAttempt(message.getMessageId(), previousAttempts,
                MAX_PUBLISH_ATTEMPTS, delaySeconds)) {
            return;
        }
        try {
            publisher.publish(RabbitMQConfig.COUPON_RECEIVE_EXCHANGE,
                    RabbitMQConfig.COUPON_RECEIVE_ROUTING_KEY,
                    message, message.getMessageId(), message.getBusinessKey());
            claims.markPublished(message.getMessageId());
        } catch (RuntimeException e) {
            log.warn("领券消息暂未确认: messageId={}, attempt={}/{}",
                    message.getMessageId(), previousAttempts + 1, MAX_PUBLISH_ATTEMPTS, e);
            try {
                claims.recordPublishError(message.getMessageId(), e.getMessage());
                if (previousAttempts + 1 >= MAX_PUBLISH_ATTEMPTS) {
                    claims.markPublishExhausted(message.getMessageId(), MAX_PUBLISH_ATTEMPTS,
                            "生产端发送尝试耗尽，请人工核对 RabbitMQ 和发券记录");
                    log.error("领券消息生产端尝试耗尽，已转人工处理: messageId={}", message.getMessageId());
                }
            } catch (RuntimeException writeError) {
                log.error("记录发布异常失败，待办记录仍可供扫描恢复: messageId={}", message.getMessageId(), writeError);
            }
        }
    }

    @Scheduled(fixedDelay = 10_000, initialDelay = 10_000)
    public void republishPending() {
        try {
            for (CouponClaimRepository.Claim claim : claims.due(100)) {
                if (claim.retryCount() >= MAX_PUBLISH_ATTEMPTS) {
                    claims.markPublishExhausted(claim.messageId(), MAX_PUBLISH_ATTEMPTS,
                            "生产端发送尝试耗尽或末次发送结果未记录，请人工核对");
                    continue;
                }
                String marker = redis.opsForValue().get(markerKey(claim.templateId(), claim.messageId()));
                if (claim.messageId().equals(marker)) {
                    publish(claim.message(), claim.retryCount());
                } else if ("INIT".equals(claim.status())) {
                    // A timeout before/inside Lua is ambiguous: never replenish stock without evidence.
                    claims.markReview(claim.messageId(), "无法确认 Redis 预扣是否完成，请人工核对");
                } else {
                    claims.markReview(claim.messageId(), "Redis 预扣标记缺失，请人工核对");
                }
            }
        } catch (RuntimeException e) {
            log.error("扫描领券待发送记录失败；下次调度会继续扫描", e);
        }
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void inspectStalePublished() {
        try {
            for (CouponClaimRepository.Claim claim : claims.stalePublished(100)) {
                if (customerCouponService.count(new LambdaQueryWrapper<CustomerCoupon>()
                        .eq(CustomerCoupon::getSourceMessageId, claim.messageId())) > 0) {
                    claims.markSuccess(claim.messageId());
                } else {
                    // The message may still be queued; do not auto-republish or compensate it.
                    claims.markReview(claim.messageId(), "Broker 已确认投递，但 5 分钟内未查到发券记录；请核对队列与日志");
                }
            }
        } catch (RuntimeException e) {
            log.error("扫描长期未落库的领券消息失败", e);
        }
    }

    public String status(String messageId, Long customerId) {
        CouponClaimRepository.Claim claim = claims.find(messageId);
        if (claim == null || !customerId.equals(claim.customerId())) {
            throw new LianqingException("领取记录不存在");
        }
        // DB is authoritative; a delayed publisher confirm or stale dead-letter cannot undo issuance.
        if (customerCouponService.count(new LambdaQueryWrapper<CustomerCoupon>()
                .eq(CustomerCoupon::getSourceMessageId, messageId)
                .eq(CustomerCoupon::getCustomerId, customerId)) > 0) {
            return "SUCCEEDED";
        }
        return claim.status();
    }

    public List<CouponClaimRepository.Claim> reviewQueue(int limit) {
        return claims.reviewQueue(Math.max(1, Math.min(limit, 100)));
    }

    public void retry(String messageId) {
        CouponClaimRepository.Claim claim = claims.find(messageId);
        if (claim == null || !"REVIEW".equals(claim.status())) {
            throw new LianqingException("只有待人工处理的领取请求可以重试");
        }
        if (!messageId.equals(redis.opsForValue().get(markerKey(claim.templateId(), messageId)))) {
            throw new LianqingException("Redis 预扣标记不存在，请先人工核对，不能直接重投");
        }
        cancellation.beginRetry(messageId);
        publish(claim.message(), 0);
    }

    public void cancel(String messageId) {
        CouponClaimRepository.Claim claim = cancellation.begin(messageId);
        Long result = redis.execute(COMPENSATE,
                List.of(stockKey(claim.templateId()), userKey(claim.templateId(), claim.customerId()),
                        markerKey(claim.templateId(), messageId)), messageId);
        if (result == null || result != 1L) {
            throw new LianqingException("无法确认 Redis 预扣，未执行取消；请人工核对");
        }
        claims.markCancelled(messageId);
    }
}
