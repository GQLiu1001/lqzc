package com.lqzc.service;

import com.lqzc.common.constant.RedisConstant;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Refresh a disposable Redis projection using a fresh, serialized database view. */
@Service
@RequiredArgsConstructor
public class StockProjectionService {
    private final StockAvailabilityRepository availability;
    private final StringRedisTemplate redis;

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void rebuild(Long itemId, String orderNo) {
        int available = availability.available(itemId, true);
        redis.opsForValue().set(RedisConstant.MALL_AVAILABLE_STOCK_PREFIX + "{" + itemId + "}",
                String.valueOf(available));
        if (orderNo != null) {
            redis.delete(RedisConstant.MALL_STOCK_HOLD_PREFIX + "{" + itemId + "}:" + orderNo);
        }
    }
}
