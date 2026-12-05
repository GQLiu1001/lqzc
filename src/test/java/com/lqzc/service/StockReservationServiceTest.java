package com.lqzc.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StockReservationServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private RedissonClient redissonClient;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private StockAvailabilityRepository availability;
    @Mock
    private StockProjectionService projection;

    private StockReservationService service;

    @BeforeEach
    void setUp() {
        service = new StockReservationService(redisTemplate, redissonClient, availability, projection);
    }

    @AfterEach
    void clearTransactionContext() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.getSynchronizations().forEach(
                    it -> it.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void committedSaleRequiresTransaction() {
        assertThrows(IllegalStateException.class,
                () -> service.reduceAvailableForCommittedSale(7L, 3, 20));
    }

    @Test
    void rollbackRestoresRedisAvailability() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        when(availability.available(7L, true)).thenReturn(20);

        service.reduceAvailableForCommittedSale(7L, 3, 20);
        List<TransactionSynchronization> synchronizations =
                TransactionSynchronizationManager.getSynchronizations();
        synchronizations.forEach(it -> it.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verify(projection).rebuild(7L, null);
    }

    @Test
    void mallAvailabilityIgnoresStaleCallerStock() {
        when(availability.available(7L, false)).thenReturn(12);

        assertEquals(12, service.getAvailableStock(7L, 999));
    }

    @Test
    void mallAvailabilityPreservesPendingReservations() {
        when(availability.available(7L, false)).thenReturn(12);

        assertEquals(12, service.getAvailableStock(7L, 20));
    }
}
