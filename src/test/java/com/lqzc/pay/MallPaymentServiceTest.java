package com.lqzc.pay;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.lqzc.common.domain.*;
import com.lqzc.common.resp.MallPayStatusResp;
import com.lqzc.service.*;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class MallPaymentServiceTest {

    private Rsa2Signer rsa2Signer;
    private MockAlipayGateway gateway;
    private OrderInfoService orderInfoService;
    private OrderDetailService orderDetailService;
    private OrderPaymentService orderPaymentService;
    private OrderStatusHistoryService orderStatusHistoryService;
    private InventoryItemService inventoryItemService;
    private InventoryLogService inventoryLogService;
    private CustomerCouponService customerCouponService;
    private LoyaltyPointsAccountService pointsAccountService;
    private LoyaltyPointsLogService pointsLogService;
    private StockReservationService stockReservationService;
    private MallPaymentService service;

    @BeforeAll
    static void initMyBatisPlusLambdaCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, OrderInfo.class);
        TableInfoHelper.initTableInfo(assistant, OrderDetail.class);
        TableInfoHelper.initTableInfo(assistant, OrderPayment.class);
        TableInfoHelper.initTableInfo(assistant, InventoryItem.class);
        TableInfoHelper.initTableInfo(assistant, CustomerCoupon.class);
        TableInfoHelper.initTableInfo(assistant, LoyaltyPointsAccount.class);
    }

    @BeforeEach
    void setUp() {
        rsa2Signer = new Rsa2Signer();
        gateway = new MockAlipayGateway(rsa2Signer);
        orderInfoService = mock(OrderInfoService.class);
        orderDetailService = mock(OrderDetailService.class);
        orderPaymentService = mock(OrderPaymentService.class);
        orderStatusHistoryService = mock(OrderStatusHistoryService.class);
        inventoryItemService = mock(InventoryItemService.class);
        inventoryLogService = mock(InventoryLogService.class);
        customerCouponService = mock(CustomerCouponService.class);
        pointsAccountService = mock(LoyaltyPointsAccountService.class);
        pointsLogService = mock(LoyaltyPointsLogService.class);
        stockReservationService = mock(StockReservationService.class);

        service = new MallPaymentService(
                gateway,
                orderInfoService,
                orderDetailService,
                orderPaymentService,
                orderStatusHistoryService,
                inventoryItemService,
                inventoryLogService,
                customerCouponService,
                pointsAccountService,
                pointsLogService,
                stockReservationService
        );
    }

    @Test
    void rsa2SignerRejectsTamperedAmountCallback() {
        gateway.createTrade("ORD-1001", new BigDecimal("199.00"), "测试订单");
        Map<String, String> tampered = gateway.buildTamperedNotifyParams("ORD-1001");

        assertFalse(gateway.verifyNotify(tampered));

        MallPaymentService.NotifyOutcome outcome = service.handleAlipayNotify(tampered);
        assertFalse(outcome.accepted());
        assertTrue(outcome.message().contains("验签失败"));
        verifyNoInteractions(orderInfoService, inventoryItemService, inventoryLogService);
    }

    @Test
    void duplicateCallbackIsIdempotentAndDeductsStockOnlyOnce() {
        OrderInfo unpaidOrder = sampleOrder(10L, "ORD-1002", new BigDecimal("288.00"), 0, 0);
        OrderInfo paidOrder = sampleOrder(10L, "ORD-1002", new BigDecimal("288.00"), 1, 1);

        OrderDetail detail = new OrderDetail();
        detail.setItemId(101L);
        detail.setAmount(5);

        InventoryItem item = new InventoryItem();
        item.setId(101L);
        item.setModel("A8001");
        item.setWarehouseNum(1);
        item.setTotalAmount(100);
        item.setVersion(0);

        gateway.createTrade("ORD-1002", new BigDecimal("288.00"), "测试订单");
        Map<String, String> notify = gateway.markPaidAndBuildNotifyParams("ORD-1002", "DUPLICATE_CALLBACK");

        when(orderInfoService.getOne(any(Wrapper.class))).thenReturn(unpaidOrder, paidOrder);
        when(orderInfoService.update(any(Wrapper.class))).thenReturn(true);
        when(orderDetailService.list(any(Wrapper.class))).thenReturn(List.of(detail));
        when(inventoryItemService.getById(101L)).thenReturn(item);
        when(inventoryItemService.update(any(Wrapper.class))).thenReturn(true);

        MallPaymentService.NotifyOutcome first = service.handleAlipayNotify(notify);
        MallPaymentService.NotifyOutcome second = service.handleAlipayNotify(notify);

        assertTrue(first.accepted());
        assertFalse(first.idempotentHit());
        assertTrue(second.accepted());
        assertTrue(second.idempotentHit());

        verify(inventoryItemService, times(1)).update(any(Wrapper.class));
        ArgumentCaptor<InventoryLog> logCaptor = ArgumentCaptor.forClass(InventoryLog.class);
        verify(inventoryLogService, times(1)).save(logCaptor.capture());
        assertEquals(-5, logCaptor.getValue().getAmountChange());
        assertTrue(logCaptor.getValue().getRemark().contains("ORD-1002"));
    }

    @Test
    void droppedCallbackIsCompensatedByActiveQueryTrade() {
        OrderInfo unpaidOrder = sampleOrder(11L, "ORD-1003", new BigDecimal("150.00"), 0, 0);
        OrderInfo paidOrder = sampleOrder(11L, "ORD-1003", new BigDecimal("150.00"), 1, 1);

        gateway.createTrade("ORD-1003", new BigDecimal("150.00"), "测试订单");
        // 仅在网关侧标记付款成功，不调用 handleAlipayNotify（模拟回调丢失）
        gateway.markPaidAndBuildNotifyParams("ORD-1003", "DROPPED_CALLBACK");

        when(orderInfoService.getOne(any(Wrapper.class))).thenReturn(unpaidOrder);
        when(orderInfoService.update(any(Wrapper.class))).thenReturn(true);
        when(orderDetailService.list(any(Wrapper.class))).thenReturn(List.of());
        when(orderInfoService.getById(11L)).thenReturn(paidOrder);

        MallPayStatusResp resp = service.queryAndSyncStatus(1L, "ORD-1003");

        assertEquals(1, resp.getPayStatus());
        verify(orderInfoService, times(1)).update(any(Wrapper.class));
    }

    @Test
    void closeTradeDetectsLatePaymentToPreventDropOrder() {
        gateway.createTrade("ORD-1004", new BigDecimal("99.00"), "卡点支付测试");
        gateway.markPaidAndBuildNotifyParams("ORD-1004", "NORMAL");

        PaymentGateway.CloseTradeResult result = gateway.closeTrade("ORD-1004");

        assertFalse(result.closed());
        assertTrue(result.alreadyPaid());
        assertNotNull(result.tradeNo());
    }

    @Test
    void refundOrderRestoresInventoryAndMarksPaymentRefunded() {
        OrderInfo paidOrder = sampleOrder(12L, "ORD-1005", new BigDecimal("300.00"), 1, 1);
        OrderDetail detail = new OrderDetail();
        detail.setItemId(201L);
        detail.setAmount(4);

        InventoryItem item = new InventoryItem();
        item.setId(201L);
        item.setModel("B6002");
        item.setWarehouseNum(2);
        item.setTotalAmount(50);
        item.setVersion(1);

        gateway.createTrade("ORD-1005", new BigDecimal("300.00"), "退款测试");
        gateway.markPaidAndBuildNotifyParams("ORD-1005", "NORMAL");

        when(orderInfoService.getOne(any(Wrapper.class))).thenReturn(paidOrder);
        when(orderInfoService.update(any(Wrapper.class))).thenReturn(true);
        when(orderDetailService.list(any(Wrapper.class))).thenReturn(List.of(detail));
        when(inventoryItemService.getById(201L)).thenReturn(item);
        when(inventoryItemService.update(any(Wrapper.class))).thenReturn(true);

        PaymentGateway.RefundTradeResult result = service.refundOrder(1L, "ORD-1005", "尺寸不合适");

        assertTrue(result.refunded());
        assertNotNull(result.refundNo());
        assertEquals(PaymentGateway.TradeStatus.TRADE_REFUNDED, gateway.queryTrade("ORD-1005").status());

        ArgumentCaptor<InventoryLog> logCaptor = ArgumentCaptor.forClass(InventoryLog.class);
        verify(inventoryLogService, times(1)).save(logCaptor.capture());
        assertEquals(4, logCaptor.getValue().getAmountChange());
        assertTrue(logCaptor.getValue().getRemark().contains("退款回补库存"));
    }

    private OrderInfo sampleOrder(Long id, String orderNo, BigDecimal amount, int orderStatus, int payStatus) {
        OrderInfo order = new OrderInfo();
        order.setId(id);
        order.setCustomerId(1L);
        order.setOrderNo(orderNo);
        order.setTotalPrice(amount);
        order.setPayableAmount(amount);
        order.setOrderStatus(orderStatus);
        order.setPayStatus(payStatus);
        order.setVersion(0);
        return order;
    }
}
