package com.lqzc.center;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.lqzc.common.domain.CustomerCoupon;
import com.lqzc.common.message.CouponReceiveMessage;
import com.lqzc.config.RabbitMQConfig;
import com.lqzc.service.CustomerCouponService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.Random;

/**
 * 优惠券领取消息消费者
 * 异步处理发券入库，削峰填谷，保护数据库
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CouponReceiveConsumer {

    private final CustomerCouponService customerCouponService;

    /**
     * 消费领券消息，异步写入数据库
     */
    @Transactional(rollbackFor = Exception.class)
    @RabbitListener(queues = RabbitMQConfig.COUPON_RECEIVE_QUEUE)
    public void handleCouponReceive(CouponReceiveMessage message) {
        validateMessage(message);

        boolean alreadyProcessed = customerCouponService.count(
                new LambdaQueryWrapper<CustomerCoupon>()
                        .eq(CustomerCoupon::getSourceMessageId, message.getMessageId())
        ) > 0;
        if (alreadyProcessed) {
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
            
            log.debug("领券入库成功: customerId={}, templateId={}, couponCode={}", 
                    message.getCustomerId(), message.getTemplateId(), coupon.getCode());
                    
        } catch (DuplicateKeyException e) {
            // 数据库唯一约束负责兜住并发重复投递。
            log.info("领券消息并发重复消费，按幂等成功处理: messageId={}", message.getMessageId());
        } catch (RuntimeException e) {
            log.error("领券入库失败: messageId={}, customerId={}, templateId={}, error={}",
                    message.getMessageId(), message.getCustomerId(), message.getTemplateId(), e.getMessage(), e);
            // 抛出异常后进入3次指数退避重试，耗尽后由Broker路由到DLQ。
            throw e;
        }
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
