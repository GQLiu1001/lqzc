package com.lqzc.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OrderReservationTimeoutScannerTest {
    @Test
    void scanDoesNotNeedRedisAndOneFailureDoesNotPreventOtherOrdersExpiring() {
        StockAvailabilityRepository repository = mock(StockAvailabilityRepository.class);
        OrderReservationTimeoutService timeout = mock(OrderReservationTimeoutService.class);
        when(repository.expiredOrderNumbers(any(), eq(100))).thenReturn(List.of("first", "second"));
        when(repository.orderItemIds("first")).thenReturn(List.of(7L));
        when(repository.orderItemIds("second")).thenReturn(List.of(8L, 9L));
        doThrow(new IllegalStateException("temporary database conflict")).when(timeout).expire("first|7");
        new OrderReservationTimeoutScanner(repository, timeout).expirePendingOrders();
        verify(timeout).expire("second|8,9");
    }
}
