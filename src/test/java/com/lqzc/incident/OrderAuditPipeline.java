package com.lqzc.incident;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

final class OrderAuditPipeline {

    private final AtomicLong audited = new AtomicLong();
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            2,
            2,
            0,
            TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(),
            new AuditThreadFactory()
    );

    void accept(AuditRequest request) {
        executor.execute(new AuditTask(request, audited));
    }

    long auditedCount() {
        return audited.get();
    }

    int pendingCount() {
        return executor.getQueue().size();
    }

    private record AuditTask(AuditRequest request, AtomicLong audited) implements Runnable {
        @Override
        public void run() {
            try {
                Thread.sleep(60);
                if (request.orderNo() != null && request.evidence().length > 0) {
                    audited.incrementAndGet();
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static final class AuditThreadFactory implements ThreadFactory {
        private int nextId;

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "order-audit-" + ++nextId);
            thread.setDaemon(true);
            return thread;
        }
    }
}
