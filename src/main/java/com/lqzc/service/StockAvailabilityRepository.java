package com.lqzc.service;

import com.lqzc.common.exception.LianqingException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

/** MySQL orders are the durable source of unpaid stock reservations. */
@Repository
@RequiredArgsConstructor
public class StockAvailabilityRepository {
    private final JdbcTemplate jdbc;

    // Backend orders historically also defaulted to source=1. The creation history
    // distinguishes actual mall reservations from already-deducted counter sales.
    private static final String PENDING_MALL_ORDER = """
            o.order_source=1 AND o.order_status=0 AND o.pay_status=0
            AND EXISTS (SELECT 1 FROM order_status_history h
                        WHERE h.order_id=o.id AND h.from_status IS NULL
                          AND h.to_status=0 AND h.remark='用户下单')
            """;

    public int available(Long itemId, boolean lock) {
        List<Integer> stocks = jdbc.queryForList(
                "SELECT total_amount FROM inventory_item WHERE id=?" + (lock ? " FOR UPDATE" : ""),
                Integer.class, itemId);
        if (stocks.isEmpty()) {
            throw new LianqingException("库存商品不存在");
        }
        // A locking read sees the latest committed reservations even when the
        // surrounding transaction already established a REPEATABLE READ snapshot.
        List<Integer> held = jdbc.queryForList("""
                SELECT d.amount FROM order_detail d JOIN order_info o ON o.id=d.order_id
                JOIN order_status_history h ON h.order_id=o.id
                  AND h.from_status IS NULL AND h.to_status=0 AND h.remark='用户下单'
                WHERE d.item_id=? AND o.order_source=1 AND o.order_status=0 AND o.pay_status=0
                """ + (lock ? " FOR UPDATE" : ""), Integer.class, itemId);
        long reserved = held.stream().mapToLong(Integer::longValue).sum();
        return (int) Math.max(0L, stocks.getFirst().longValue() - reserved);
    }

    public List<String> expiredOrderNumbers(java.util.Date before, int limit) {
        return jdbc.queryForList("SELECT o.order_no FROM order_info o WHERE "
                + PENDING_MALL_ORDER + " AND o.create_time<=? ORDER BY o.id LIMIT ?",
                String.class, new java.sql.Timestamp(before.getTime()), limit);
    }

    public List<Long> orderItemIds(String orderNo) {
        return jdbc.queryForList("""
                SELECT DISTINCT d.item_id FROM order_detail d JOIN order_info o ON o.id=d.order_id
                WHERE o.order_no=? ORDER BY d.item_id
                """, Long.class, orderNo);
    }
}
