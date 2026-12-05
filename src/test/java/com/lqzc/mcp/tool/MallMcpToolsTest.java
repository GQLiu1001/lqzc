package com.lqzc.mcp.tool;

import com.baomidou.mybatisplus.extension.conditions.query.QueryChainWrapper;
import com.lqzc.common.constant.RedisConstant;
import com.lqzc.common.domain.InventoryItem;
import com.lqzc.mcp.dto.InventoryLookupResponse;
import com.lqzc.mcp.dto.TopSalesItem;
import com.lqzc.service.DriverService;
import com.lqzc.service.InventoryItemService;
import com.lqzc.service.OrderDetailService;
import com.lqzc.service.OrderInfoService;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.DefaultTypedTuple;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MallMcpToolsTest {

    @Test
    @SuppressWarnings("unchecked")
    void shouldReturnInventoryFromLocalService() {
        InventoryItemService inventoryItemService = mock(InventoryItemService.class);
        QueryChainWrapper<InventoryItem> query = mock(QueryChainWrapper.class);
        InventoryItem item = new InventoryItem();
        item.setId(1L);
        item.setModel("TA800-01");
        item.setManufacturer("LQZC");
        item.setSpecification("800x800");
        item.setCategory(2);
        item.setSurface(1);
        item.setWarehouseNum(3);
        item.setTotalAmount(120);
        item.setUnitPerBox(4);
        item.setSellingPrice(new BigDecimal("168.00"));
        item.setRemark("热销型号");
        when(inventoryItemService.query()).thenReturn(query);
        when(query.eq("model", "TA800-01")).thenReturn(query);
        when(query.one()).thenReturn(item);

        InventoryLookupResponse actual = tools(inventoryItemService, mock(StringRedisTemplate.class))
                .getInventoryByModel(" TA800-01 ");

        assertThat(actual).isEqualTo(new InventoryLookupResponse(
                1L, "TA800-01", "LQZC", "800x800", 2, "地砖", 1, "抛光",
                3, "仓库3", 120, 4, new BigDecimal("168.00"), "热销型号"
        ));
        verify(query).eq("model", "TA800-01");
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldReturnTopSalesFromRedis() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ZSetOperations<String, String> zSetOperations = mock(ZSetOperations.class);
        Set<ZSetOperations.TypedTuple<String>> tuples = new LinkedHashSet<>();
        tuples.add(new DefaultTypedTuple<>("TA800-01", 88.0));
        tuples.add(new DefaultTypedTuple<>("TB600-09", 66.0));
        when(redis.opsForZSet()).thenReturn(zSetOperations);
        when(zSetOperations.reverseRangeWithScores(RedisConstant.HOT_SALES, 0, 4))
                .thenReturn(tuples);

        List<TopSalesItem> actual = tools(mock(InventoryItemService.class), redis).getTopSales();

        assertThat(actual).containsExactly(
                new TopSalesItem("TA800-01", 88),
                new TopSalesItem("TB600-09", 66)
        );
    }

    private MallMcpTools tools(InventoryItemService inventoryItemService, StringRedisTemplate redis) {
        return new MallMcpTools(
                inventoryItemService,
                mock(OrderInfoService.class),
                mock(OrderDetailService.class),
                mock(DriverService.class),
                redis
        );
    }
}
