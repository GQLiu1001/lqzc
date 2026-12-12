package com.lqzc.service;

import com.lqzc.common.exception.LianqingException;
import com.lqzc.common.message.CouponReceiveMessage;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.never;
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
        when(claims.startPublishAttempt(any(String.class), anyInt(), anyInt(), anyInt()))
                .thenReturn(true);
        doThrow(new RuntimeException("broker unavailable")).when(publisher)
                .publish(any(String.class), any(String.class), any(CouponReceiveMessage.class),
                        any(String.class), any(String.class));

        CouponReceiveMessage accepted = service.accept(1L, 2L, "券", new Date(), 1);

        assertNotNull(accepted.getMessageId());
        InOrder order = inOrder(claims, redis, publisher);
        order.verify(claims).create(any(CouponReceiveMessage.class));
        order.verify(redis).execute(any(RedisScript.class), anyList(), any(String.class), any(String.class));
        order.verify(claims).markReserved(accepted.getMessageId());
        order.verify(claims).startPublishAttempt(accepted.getMessageId(), 0, 5, 15);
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
                "message", 1L, 2L, "券", new Date(), "REVIEW", null, new Date(), 0, null);
        when(cancellation.begin("message")).thenReturn(claim);
        when(redis.execute(any(RedisScript.class), anyList(), any(String.class))).thenReturn(1L);

        service.cancel("message");

        InOrder order = inOrder(cancellation, redis, claims);
        order.verify(cancellation).begin("message");
        order.verify(redis).execute(any(RedisScript.class), anyList(), any(String.class));
        order.verify(claims).markCancelled("message");
    }

    @Test
    void finalPublisherFailureMovesClaimToManualReview() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        CouponClaimRepository claims = mock(CouponClaimRepository.class);
        ReliableRabbitPublisher publisher = mock(ReliableRabbitPublisher.class);
        CouponClaimService service = new CouponClaimService(redis, claims,
                mock(CustomerCouponService.class), mock(CouponClaimCancellationService.class), publisher);
        CouponClaimRepository.Claim claim = new CouponClaimRepository.Claim(
                "message", 1L, 2L, "券", new Date(), "PENDING", null, new Date(), 4, new Date());
        when(claims.due(100)).thenReturn(List.of(claim));
        when(redis.opsForValue()).thenReturn(mock(ValueOperations.class));
        when(redis.opsForValue().get(CouponClaimService.markerKey(2L, "message"))).thenReturn("message");
        when(claims.startPublishAttempt("message", 4, 5, 15)).thenReturn(true);
        doThrow(new RuntimeException("broker unavailable")).when(publisher)
                .publish(any(String.class), any(String.class), any(CouponReceiveMessage.class),
                        any(String.class), any(String.class));

        service.republishPending();

        verify(claims).recordPublishError("message", "broker unavailable");
        verify(claims).markPublishExhausted("message", 5,
                "生产端发送尝试耗尽，请人工核对 RabbitMQ 和发券记录");
    }

    @Test
    void secondAttemptUsesExponentialBackoff() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        CouponClaimRepository claims = mock(CouponClaimRepository.class);
        ReliableRabbitPublisher publisher = mock(ReliableRabbitPublisher.class);
        CouponClaimService service = new CouponClaimService(redis, claims,
                mock(CustomerCouponService.class), mock(CouponClaimCancellationService.class), publisher);
        when(claims.due(100)).thenReturn(List.of(new CouponClaimRepository.Claim(
                "message", 1L, 2L, "券", new Date(), "PENDING", null, new Date(), 1, new Date())));
        when(redis.opsForValue()).thenReturn(mock(ValueOperations.class));
        when(redis.opsForValue().get(CouponClaimService.markerKey(2L, "message"))).thenReturn("message");
        when(claims.startPublishAttempt("message", 1, 5, 30)).thenReturn(true);

        service.republishPending();

        verify(claims).startPublishAttempt("message", 1, 5, 30);
        verify(publisher).publish(any(String.class), any(String.class),
                any(CouponReceiveMessage.class), any(String.class), any(String.class));
        verify(claims).markPublished("message");
    }

    @Test
    void exhaustedAttemptAfterCrashIsNotPublishedAgain() {
        CouponClaimRepository claims = mock(CouponClaimRepository.class);
        ReliableRabbitPublisher publisher = mock(ReliableRabbitPublisher.class);
        CouponClaimService service = new CouponClaimService(mock(StringRedisTemplate.class), claims,
                mock(CustomerCouponService.class), mock(CouponClaimCancellationService.class), publisher);
        when(claims.due(100)).thenReturn(List.of(new CouponClaimRepository.Claim(
                "message", 1L, 2L, "券", new Date(), "PENDING", null, new Date(), 5, new Date())));

        service.republishPending();

        verify(claims).markPublishExhausted("message", 5,
                "生产端发送尝试耗尽或末次发送结果未记录，请人工核对");
        verify(publisher, never()).publish(any(String.class), any(String.class),
                any(CouponReceiveMessage.class), any(String.class), any(String.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void precheckRejectsZeroStockWithoutTouchingDatabase() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        CouponClaimRepository claims = mock(CouponClaimRepository.class);
        CustomerCouponService customerCouponService = mock(CustomerCouponService.class);
        CouponClaimService service = new CouponClaimService(redis, claims,
                customerCouponService, mock(CouponClaimCancellationService.class), mock(ReliableRabbitPublisher.class));
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(CouponClaimService.stockKey(2L))).thenReturn("0");

        LianqingException ex = assertThrows(LianqingException.class,
                () -> service.accept(1L, 2L, "券", new Date(), 1));

        assertEquals("优惠券已被抢光", ex.getMessage());
        verifyNoInteractions(claims, customerCouponService);
        verify(redis, never()).execute(any(RedisScript.class), anyList(), any(String.class), any(String.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void precheckRejectsUserLimitWithoutTouchingDatabase() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        CouponClaimRepository claims = mock(CouponClaimRepository.class);
        CustomerCouponService customerCouponService = mock(CustomerCouponService.class);
        CouponClaimService service = new CouponClaimService(redis, claims,
                customerCouponService, mock(CouponClaimCancellationService.class), mock(ReliableRabbitPublisher.class));
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(CouponClaimService.stockKey(2L))).thenReturn("10");
        when(valueOps.get(CouponClaimService.userKey(2L, 1L))).thenReturn("1");

        LianqingException ex = assertThrows(LianqingException.class,
                () -> service.accept(1L, 2L, "券", new Date(), 1));

        assertEquals("已达领取上限", ex.getMessage());
        verifyNoInteractions(claims, customerCouponService);
        verify(redis, never()).execute(any(RedisScript.class), anyList(), any(String.class), any(String.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void precheckRedisFailureFallsThroughToLua() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        CouponClaimRepository claims = mock(CouponClaimRepository.class);
        ReliableRabbitPublisher publisher = mock(ReliableRabbitPublisher.class);
        CouponClaimService service = new CouponClaimService(redis, claims,
                mock(CustomerCouponService.class), mock(CouponClaimCancellationService.class), publisher);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(CouponClaimService.stockKey(2L))).thenThrow(new RuntimeException("redis timeout"));
        when(redis.execute(any(RedisScript.class), anyList(), any(String.class), any(String.class))).thenReturn(1L);
        when(claims.startPublishAttempt(any(String.class), anyInt(), anyInt(), anyInt())).thenReturn(true);

        CouponReceiveMessage accepted = service.accept(1L, 2L, "券", new Date(), 1);

        assertNotNull(accepted.getMessageId());
        verify(claims).create(any(CouponReceiveMessage.class));
        verify(claims).markReserved(accepted.getMessageId());
    }
}
