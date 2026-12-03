package com.threadflow.service;

import com.threadflow.dto.MockResponse;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Models waiting for an asynchronous I/O response without parking a worker. */
@Service
public class NonBlockingProcessingService {
    private final ScheduledThreadPoolExecutor scheduler;
    private final ThreadPoolExecutor completions;
    private final Semaphore capacity;
    private final int limit;
    private final ServerMetricsService metrics;

    public NonBlockingProcessingService(ServerMetricsService metrics,
            @Value("${threadflow.executor.workers:16}") int workers,
            @Value("${threadflow.executor.queue-capacity:250}") int queueCapacity) {
        this.metrics = metrics;
        this.limit = Math.addExact(workers, queueCapacity);
        this.capacity = new Semaphore(limit);
        var sequence = new AtomicInteger();
        scheduler = new ScheduledThreadPoolExecutor(1,
                task -> new Thread(task, "io-timer"));
        completions = new ThreadPoolExecutor(workers, workers, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(limit),
                task -> new Thread(task, "io-completion-" + sequence.incrementAndGet()),
                new ThreadPoolExecutor.AbortPolicy());
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.setExecuteExistingDelayedTasksAfterShutdownPolicy(true);
    }

    public CompletableFuture<MockResponse> process(long requestId, int delayMs) {
        if (!capacity.tryAcquire()) throw new RejectedExecutionException("I/O capacity is full");
        long started = System.nanoTime();
        var response = new CompletableFuture<MockResponse>();
        try {
            Runnable complete = () -> {
                try {
                    long elapsed = System.nanoTime() - started;
                    metrics.recordSuccessful();
                    response.complete(new MockResponse(requestId, "PROCESSED",
                            TimeUnit.NANOSECONDS.toMicros(elapsed), Thread.currentThread().getName(),
                            TimeUnit.NANOSECONDS.toMicros(Math.max(0, elapsed - TimeUnit.MILLISECONDS.toNanos(delayMs)))));
                } catch (RuntimeException failure) {
                    response.completeExceptionally(failure);
                } finally {
                    capacity.release();
                }
            };
            scheduler.schedule(() -> {
                try {
                    completions.execute(complete);
                } catch (RejectedExecutionException stopped) {
                    capacity.release();
                    response.completeExceptionally(stopped);
                }
            }, delayMs, TimeUnit.MILLISECONDS);
        } catch (RuntimeException failure) {
            capacity.release();
            throw failure;
        }
        return response;
    }

    public Map<String, Integer> snapshot() {
        return Map.of("configuredWorkers", completions.getCorePoolSize(), "timerThreads", 1, "outstandingLimit", limit,
                "outstandingRequests", limit - capacity.availablePermits(),
                "scheduledTasks", scheduler.getQueue().size(), "readyCompletions", completions.getQueue().size(),
                "activeWorkers", completions.getActiveCount());
    }

    @PreDestroy
    public void close() {
        scheduler.shutdown();
        try {
            if (!scheduler.awaitTermination(10, TimeUnit.SECONDS)) scheduler.shutdownNow();
        } catch (InterruptedException interrupted) {
            scheduler.shutdownNow();
            Thread.currentThread().interrupt();
        } finally {
            completions.shutdown();
        }
    }
}
