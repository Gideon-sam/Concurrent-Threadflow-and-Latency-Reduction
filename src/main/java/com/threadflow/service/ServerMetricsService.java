package com.threadflow.service;

import com.threadflow.dto.MetricsResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.LongAdder;

@Service
public class ServerMetricsService {
    private final LongAdder received = new LongAdder();
    private final LongAdder successful = new LongAdder();
    private final LongAdder rejected = new LongAdder();
    private final ThreadPoolExecutor executor;

    public ServerMetricsService(@Qualifier("mockProcessingExecutor") ThreadPoolExecutor executor) {
        this.executor = executor;
    }

    public void recordReceived() {
        received.increment();
    }

    public void recordSuccessful() {
        successful.increment();
    }

    public void recordRejected() {
        rejected.increment();
    }

    public MetricsResponse snapshot() {
        return new MetricsResponse(
                received.sum(),
                successful.sum(),
                rejected.sum(),
                executor.getActiveCount(),
                executor.getCorePoolSize(),
                executor.getQueue().size(),
                executor.getCompletedTaskCount());
    }
}
