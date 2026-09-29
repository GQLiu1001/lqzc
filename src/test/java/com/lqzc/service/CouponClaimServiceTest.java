package com.lqzc.service;

import com.lqzc.common.message.CouponReceiveMessage;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CouponClaimServiceTest {
    @Test
    void publisherFailureLeavesAcceptedIntentForLaterRetry() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        CouponClaimRepository claims = mock(CouponClaimRepository.class);
        ReliableRabbitPublisher publisher = mock(ReliableRabbitPublisher.class);
        CouponClaimService service = new CouponClaimService(redis, claims,
                mock(CustomerCouponService.class), mock(CouponClaimCancellationService.class), publisher);
        when(redis.opsForValue()).thenReturn(mock(ValueOperations.class));
        when(redis.execute(any(RedisScript.class), anyList(), any(String.class), any(String.class)))
                .thenReturn(1L);
        doThrow(new RuntimeException("broker unavailable")).when(publisher)
                .publish(any(String.class), any(String.class), any(CouponReceiveMessage.class),
                        any(String.class), any(String.class));

        CouponReceiveMessage accepted = service.accept(1L, 2L, "券", new Date(), 1);

        assertNotNull(accepted.getMessageId());
        InOrder order = inOrder(claims, redis, publisher);
        order.verify(claims).create(any(CouponReceiveMessage.class));
        order.verify(redis).execute(any(RedisScript.class), anyList(), any(String.class), any(String.class));
        order.verify(claims).markReserved(accepted.getMessageId());
        order.verify(publisher).publish(any(String.class), any(String.class),
                any(CouponReceiveMessage.class), any(String.class), any(String.class));
        verify(claims).recordPublishError(accepted.getMessageId(), "broker unavailable");
    }

    @Test
    void redisKeysForOneTemplateShareClusterHashSlot() {
        assertEquals("coupon:{2}:stock", CouponClaimService.stockKey(2L));
        assertEquals("coupon:{2}:user:received:1", CouponClaimService.userKey(2L, 1L));
        assertEquals("coupon:{2}:claim:message", CouponClaimService.markerKey(2L, "message"));
    }

    @Test
    void cancellationCompensatesOnlyAfterDatabaseBlocksConsumers() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        CouponClaimRepository claims = mock(CouponClaimRepository.class);
        CouponClaimCancellationService cancellation = mock(CouponClaimCancellationService.class);
        CouponClaimService service = new CouponClaimService(redis, claims,
                mock(CustomerCouponService.class), cancellation, mock(ReliableRabbitPublisher.class));
        CouponClaimRepository.Claim claim = new CouponClaimRepository.Claim(
                "message", 1L, 2L, "券", new Date(), "REVIEW", null, new Date());
        when(cancellation.begin("message")).thenReturn(claim);
        when(redis.execute(any(RedisScript.class), anyList(), any(String.class))).thenReturn(1L);

        service.cancel("message");

        InOrder order = inOrder(cancellation, redis, claims);
        order.verify(cancellation).begin("message");
        order.verify(redis).execute(any(RedisScript.class), anyList(), any(String.class));
        order.verify(claims).markCancelled("message");
    }
}
