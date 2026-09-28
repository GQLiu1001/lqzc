package com.lqzc.center;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.lqzc.common.domain.CustomerCoupon;
import com.lqzc.common.message.CouponReceiveMessage;
import com.lqzc.service.CustomerCouponService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CouponReceiveConsumerTest {

    @Test
    void duplicateMessageDoesNotCreateAnotherCoupon() {
        CustomerCouponService service = mock(CustomerCouponService.class);
        when(service.count(any(Wrapper.class))).thenReturn(1L);
        CouponReceiveConsumer consumer = new CouponReceiveConsumer(service);

        consumer.handleCouponReceive(new CouponReceiveMessage(1L, 2L, "test", new Date()));

        verify(service, never()).save(any(CustomerCoupon.class));
    }

    @Test
    void newMessagePersistsItsMessageId() {
        CustomerCouponService service = mock(CustomerCouponService.class);
        when(service.count(any(Wrapper.class))).thenReturn(0L);
        when(service.save(any(CustomerCoupon.class))).thenReturn(true);
        CouponReceiveConsumer consumer = new CouponReceiveConsumer(service);
        CouponReceiveMessage message = new CouponReceiveMessage(1L, 2L, "test", new Date());

        consumer.handleCouponReceive(message);

        ArgumentCaptor<CustomerCoupon> captor = ArgumentCaptor.forClass(CustomerCoupon.class);
        verify(service).save(captor.capture());
        assertEquals(message.getMessageId(), captor.getValue().getSourceMessageId());
    }
}
