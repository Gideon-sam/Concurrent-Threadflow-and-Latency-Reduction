package com.threadflow.service;

import com.threadflow.dto.MockResponse;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

@Service
public class MockProcessingService {
    private final ServerMetricsService metrics;

    public MockProcessingService(ServerMetricsService metrics) {
        this.metrics = metrics;
    }

    public MockResponse process(long requestId, int delayMs, long enqueuedAtNanos) {
        long started = System.nanoTime();
        long queueWaitMicros = enqueuedAtNanos == 0L
                ? 0L
                : TimeUnit.NANOSECONDS.toMicros(started - enqueuedAtNanos);
        try {
            // This intentionally models blocking work. On the async endpoint it blocks only
            // a dedicated application worker, not the servlet request-handling thread.
            Thread.sleep(delayMs);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Mock processing was interrupted", interrupted);
        }
        long durationMicros = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - started);
        metrics.recordSuccessful();
        return new MockResponse(
                requestId,
                "PROCESSED",
                durationMicros,
                Thread.currentThread().getName(),
                queueWaitMicros);
    }
}
