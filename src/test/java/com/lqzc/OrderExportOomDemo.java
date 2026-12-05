package com.lqzc;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** A self-contained order export scenario for inspecting a less obvious heap OOM. */
public class OrderExportOomDemo {

    private static final int ORDERS_PER_JOB = 500;
    private static final int TOTAL_JOBS = 300;
    private static final int BOUNDED_CACHE_SIZE = 8;
    private static final Map<Integer, ExportJob> COMPLETED_JOBS = new ConcurrentHashMap<>();
    private static byte[] emergencyBuffer = new byte[1024 * 1024];

    public static void main(String[] args) throws InterruptedException {
        boolean bounded = args.length > 0 && "--bounded".equals(args[0]);
        try {
            for (int jobId = 1; jobId <= TOTAL_JOBS; jobId++) {
                ExportJob finishedJob = buildExportJob(jobId);
                COMPLETED_JOBS.put(jobId, finishedJob);

                if (bounded && jobId > BOUNDED_CACHE_SIZE) {
                    COMPLETED_JOBS.remove(jobId - BOUNDED_CACHE_SIZE);
                }
                if (jobId % 10 == 0) {
                    System.out.println("Finished " + jobId + " jobs; cached " + COMPLETED_JOBS.size());
                }
                Thread.sleep(80);
            }
            System.out.println("Completed all jobs; cached " + COMPLETED_JOBS.size());
        } catch (OutOfMemoryError error) {
            emergencyBuffer = null;
            System.err.println("OOM with " + COMPLETED_JOBS.size() + " completed jobs in memory");
            throw error;
        }
    }

    private static ExportJob buildExportJob(int jobId) {
        List<OrderRow> orders = new ArrayList<>(ORDERS_PER_JOB);
        for (int row = 0; row < ORDERS_PER_JOB; row++) {
            String orderNo = "ORD-" + jobId + "-" + row;
            String remark = ("客户备注 " + orderNo + "：瓷砖要分批送货，提前电话确认地址与楼层。")
                    .repeat(18);
            List<OrderItem> items = List.of(
                    new OrderItem("TA800-01", 3),
                    new OrderItem("TB600-09", 5)
            );
            orders.add(new OrderRow(orderNo, "客户" + row, "上海市示例路" + row + "号", remark, items));
        }
        return new ExportJob(jobId, orders);
    }

    private record ExportJob(int jobId, List<OrderRow> orders) {}

    private record OrderRow(
            String orderNo,
            String customerName,
            String address,
            String remark,
            List<OrderItem> items
    ) {}

    private record OrderItem(String model, int quantity) {}
}
