package com.lqzc.incident;

import java.util.List;

record AuditRequest(
        String orderNo,
        long customerId,
        List<OrderLine> lines,
        String deliveryNote,
        byte[] evidence
) {
    static AuditRequest example(int sequence) {
        String orderNo = "PROMO-" + sequence;
        List<OrderLine> lines = List.of(
                new OrderLine("TA800-01", 3),
                new OrderLine("TB600-09", 5),
                new OrderLine("TC750-02", 2)
        );
        String deliveryNote = ("订单 " + orderNo + " 的瓷砖需核对批次、地址和预约时间。")
                .repeat(32);
        byte[] evidence = new byte[24 * 1024];
        evidence[0] = (byte) sequence;
        return new AuditRequest(orderNo, 10_000L + sequence, lines, deliveryNote, evidence);
    }

    record OrderLine(String model, int quantity) {
    }
}
