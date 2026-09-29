package com.lqzc.center;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.lqzc.common.domain.CustomerCoupon;
import com.lqzc.common.message.CouponReceiveMessage;
import com.lqzc.config.RabbitMQConfig;
import com.lqzc.service.CustomerCouponService;
import com.lqzc.service.CouponClaimRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Date;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/**
 * 优惠券领取消息消费者
 * 异步处理发券入库，削峰填谷，保护数据库
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CouponReceiveConsumer {

    private final CustomerCouponService customerCouponService;
    private final CouponClaimRepository claims;
    private final StringRedisTemplate redis;

    /**
     * 消费领券消息，异步写入数据库
     */
    @Transactional(rollbackFor = Exception.class)
    @RabbitListener(queues = RabbitMQConfig.COUPON_RECEIVE_QUEUE)
    public void handleCouponReceive(CouponReceiveMessage message) {
        validateMessage(message);

        // Serialize with an operator cancellation. The row lock is held until the coupon insert commits.
        CouponClaimRepository.Claim claim = claims.lock(message.getMessageId());
        if (claim != null && ("CANCELLED".equals(claim.status()) || "CANCELLING".equals(claim.status()))) {
            log.info("领券请求已取消，不再发券: messageId={}", message.getMessageId());
            return;
        }

        boolean alreadyProcessed = customerCouponService.count(
                new LambdaQueryWrapper<CustomerCoupon>()
                        .eq(CustomerCoupon::getSourceMessageId, message.getMessageId())
        ) > 0;
        if (alreadyProcessed) {
            if (claim != null) {
                claims.markSuccess(message.getMessageId());
                expireMarkerAfterCommit(message);
            }
            log.info("领券消息已处理，跳过重复消费: messageId={}", message.getMessageId());
            return;
        }

        try {
            log.debug("收到领券消息: messageId={}, customerId={}, templateId={}",
                    message.getMessageId(), message.getCustomerId(), message.getTemplateId());
            
            // 保存领券记录到数据库
            CustomerCoupon coupon = new CustomerCoupon();
            coupon.setCustomerId(message.getCustomerId());
            coupon.setTemplateId(message.getTemplateId());
            coupon.setStatus(0); // 未使用
            coupon.setCode(generateCouponCode());
            coupon.setObtainedChannel("MALL");
            coupon.setSourceMessageId(message.getMessageId());
            coupon.setExpireTime(message.getExpireTime());
            coupon.setCreateTime(new Date());
            
            if (!customerCouponService.save(coupon)) {
                throw new IllegalStateException("领券记录写入数据库失败");
            }
            if (claim != null) {
                claims.markSuccess(message.getMessageId());
                expireMarkerAfterCommit(message);
            }
            
            log.debug("领券入库成功: customerId={}, templateId={}, couponCode={}", 
                    message.getCustomerId(), message.getTemplateId(), coupon.getCode());
                    
        } catch (DuplicateKeyException e) {
            // Only a collision on the same source_message_id is an idempotent success.
            if (customerCouponService.count(new LambdaQueryWrapper<CustomerCoupon>()
                    .eq(CustomerCoupon::getSourceMessageId, message.getMessageId())) == 0) {
                recordFailureAfterRollback(message.getMessageId(), e);
                throw e;
            }
            if (claim != null) {
                claims.markSuccess(message.getMessageId());
                expireMarkerAfterCommit(message);
            }
            log.info("领券消息并发重复消费，按幂等成功处理: messageId={}", message.getMessageId());
        } catch (RuntimeException e) {
            log.error("领券入库失败: messageId={}, customerId={}, templateId={}, error={}",
                    message.getMessageId(), message.getCustomerId(), message.getTemplateId(), e.getMessage(), e);
            recordFailureAfterRollback(message.getMessageId(), e);
            // 抛出异常后进入3次指数退避重试，耗尽后由Broker路由到DLQ。
            throw e;
        }
    }

    private void recordFailureAfterRollback(String messageId, RuntimeException cause) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        String detail = cause.getClass().getSimpleName() + ": " + cause.getMessage();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    try {
                        claims.recordConsumerError(messageId, detail);
                    } catch (RuntimeException logError) {
                        log.error("记录消费失败原因失败: messageId={}", messageId, logError);
                    }
                }
            }
        });
    }

    private void expireMarkerAfterCommit(CouponReceiveMessage message) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    redis.expire(com.lqzc.service.CouponClaimService.markerKey(
                            message.getTemplateId(), message.getMessageId()), 30, TimeUnit.DAYS);
                } catch (RuntimeException cleanupError) {
                    log.warn("发券已入库，但清理 Redis 预扣标记失败: messageId={}", message.getMessageId(), cleanupError);
                }
            }
        });
    }

    private void validateMessage(CouponReceiveMessage message) {
        if (message == null
                || message.getMessageId() == null || message.getMessageId().isBlank()
                || message.getCustomerId() == null
                || message.getTemplateId() == null) {
            throw new IllegalArgumentException("领券消息缺少必要业务字段");
        }
    }

    /**
     * 生成优惠券码
     */
    private String generateCouponCode() {
        return "CPN" + System.currentTimeMillis() + String.format("%04d", new Random().nextInt(10000));
    }
}
