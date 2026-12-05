package com.lqzc.center;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.lqzc.common.domain.Driver;
import com.lqzc.common.domain.DriverIncomeLog;
import com.lqzc.common.domain.OrderInfo;
import com.lqzc.common.message.DriverIncomeMessage;
import com.lqzc.mapper.DriverIncomeLogMapper;
import com.lqzc.mapper.DriverMapper;
import com.lqzc.mapper.OrderInfoMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RabbitCenterTest {

    @Test
    void duplicateIncomeMessageDoesNotIncreaseDriverMoneyAgain() {
        OrderInfoMapper orderMapper = mock(OrderInfoMapper.class);
        DriverMapper driverMapper = mock(DriverMapper.class);
        DriverIncomeLogMapper incomeLogMapper = mock(DriverIncomeLogMapper.class);
        when(incomeLogMapper.selectCount(any(Wrapper.class))).thenReturn(1L);
        RabbitCenter consumer = new RabbitCenter(orderMapper, driverMapper, incomeLogMapper);

        consumer.addDriverMoney(new DriverIncomeMessage("ORDER-1"));

        verify(driverMapper, never()).incrementMoney(any(), any());
    }

    @Test
    void newIncomeMessageCreatesLedgerBeforeIncrementingBalance() {
        OrderInfoMapper orderMapper = mock(OrderInfoMapper.class);
        DriverMapper driverMapper = mock(DriverMapper.class);
        DriverIncomeLogMapper incomeLogMapper = mock(DriverIncomeLogMapper.class);
        when(incomeLogMapper.selectCount(any(Wrapper.class))).thenReturn(0L);

        OrderInfo order = new OrderInfo();
        order.setOrderNo("ORDER-2");
        order.setDriverId(7L);
        order.setDeliveryFee(BigDecimal.valueOf(18));
        when(orderMapper.selectByOrderNo("ORDER-2")).thenReturn(order);
        when(driverMapper.selectById(7L)).thenReturn(new Driver());
        when(incomeLogMapper.insert(any(DriverIncomeLog.class))).thenReturn(1);
        when(driverMapper.incrementMoney(7L, BigDecimal.valueOf(18))).thenReturn(1);

        RabbitCenter consumer = new RabbitCenter(orderMapper, driverMapper, incomeLogMapper);
        DriverIncomeMessage message = new DriverIncomeMessage("ORDER-2");
        consumer.addDriverMoney(message);

        ArgumentCaptor<DriverIncomeLog> captor = ArgumentCaptor.forClass(DriverIncomeLog.class);
        verify(incomeLogMapper).insert(captor.capture());
        assertEquals(message.getMessageId(), captor.getValue().getMessageId());
        verify(driverMapper).incrementMoney(7L, BigDecimal.valueOf(18));
    }
}
