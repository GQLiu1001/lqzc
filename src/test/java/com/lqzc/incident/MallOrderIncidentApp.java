package com.lqzc.incident;

/** Generates local promotion traffic for an order audit incident exercise. */
public final class MallOrderIncidentApp {

    private static byte[] emergencySpace = new byte[2 * 1024 * 1024];

    private MallOrderIncidentApp() {
    }

    public static void main(String[] args) throws InterruptedException {
        OrderAuditPipeline auditPipeline = new OrderAuditPipeline();
        int accepted = 0;
        System.out.println("Promotion traffic started: simulated /mall/order/create requests");

        try {
            for (int sequence = 1; sequence <= 50_000; sequence++) {
                AuditRequest request = AuditRequest.example(sequence);
                auditPipeline.accept(request);
                accepted = sequence;

                if (sequence % 500 == 0) {
                    System.out.println("accepted=" + accepted
                            + " audited=" + auditPipeline.auditedCount()
                            + " pending=" + auditPipeline.pendingCount()
                            + " heapUsedMiB=" + usedHeapMiB());
                }
                Thread.sleep(2);
            }
            System.out.println("Traffic finished: accepted=" + accepted);
        } catch (OutOfMemoryError error) {
            emergencySpace = null;
            System.err.println("Incident: Java heap space; accepted=" + accepted
                    + " audited=" + auditPipeline.auditedCount()
                    + " pending=" + auditPipeline.pendingCount());
            throw error;
        }
    }

    private static long usedHeapMiB() {
        Runtime runtime = Runtime.getRuntime();
        return (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024);
    }
}
