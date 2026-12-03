package com.threadflow.benchmark;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class SyncBenchmarkRunner {
    private final HttpClient client;
    private final ObjectMapper mapper;

    public SyncBenchmarkRunner(BenchmarkConfig config) {
        this(HttpClient.newBuilder()
                .connectTimeout(config.timeout())
                .version(HttpClient.Version.HTTP_1_1)
                .build(), new ObjectMapper());
    }

    SyncBenchmarkRunner(HttpClient client, ObjectMapper mapper) {
        this.client = client;
        this.mapper = mapper;
    }

    public BenchmarkResult run(BenchmarkConfig config) {
        ConcurrentLinkedQueue<RequestResult> results = new ConcurrentLinkedQueue<>();
        AtomicInteger nextRequestId = new AtomicInteger(1);
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maximumInFlight = new AtomicInteger();
        AtomicBoolean interrupted = new AtomicBoolean();
        int lanes = Math.min(config.concurrency(), config.requests());
        CountDownLatch finished = new CountDownLatch(lanes);
        AtomicInteger threadSequence = new AtomicInteger();
        ThreadFactory threadFactory = task -> new Thread(task, "benchmark-sync-" + threadSequence.incrementAndGet());
        ThreadPoolExecutor workers = new ThreadPoolExecutor(
                config.concurrency(), config.concurrency(), 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(config.concurrency()), threadFactory,
                new ThreadPoolExecutor.AbortPolicy());

        long benchmarkStarted = System.nanoTime();
        for (int lane = 0; lane < lanes; lane++) {
            workers.execute(() -> {
                try {
                    while (!interrupted.get() && !Thread.currentThread().isInterrupted()) {
                        int requestId = nextRequestId.getAndIncrement();
                        if (requestId > config.requests()) break;
                        long started = System.nanoTime();
                        int current = inFlight.incrementAndGet();
                        maximumInFlight.accumulateAndGet(current, Math::max);
                        try {
                            HttpRequest request = request(config, requestId);
                            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                            results.add(BenchmarkSupport.response(requestId, started, response, mapper));
                        } catch (InterruptedException externalInterrupt) {
                            results.add(BenchmarkSupport.failure(requestId, started, externalInterrupt));
                            interrupted.set(true);
                            Thread.currentThread().interrupt();
                        } catch (Exception failure) {
                            results.add(BenchmarkSupport.failure(requestId, started, failure));
                        } finally {
                            inFlight.decrementAndGet();
                        }
                    }
                } finally {
                    finished.countDown();
                }
            });
        }
        awaitEvenIfInterrupted(finished, interrupted);
        workers.shutdown();
        awaitTermination(workers, interrupted);
        long duration = System.nanoTime() - benchmarkStarted;
        return BenchmarkResult.create(config, new ArrayList<>(results), duration, maximumInFlight.get(), interrupted.get());
    }

    private static HttpRequest request(BenchmarkConfig config, int requestId) {
        return HttpRequest.newBuilder(config.requestUri(requestId))
                .timeout(config.timeout())
                .header("Accept", "application/json")
                .GET()
                .build();
    }

    private static void awaitEvenIfInterrupted(CountDownLatch latch, AtomicBoolean interrupted) {
        boolean restoreInterrupt = false;
        while (latch.getCount() > 0) {
            try {
                latch.await();
            } catch (InterruptedException failure) {
                interrupted.set(true);
                restoreInterrupt = true;
            }
        }
        if (restoreInterrupt) Thread.currentThread().interrupt();
    }

    private static void awaitTermination(ThreadPoolExecutor executor, AtomicBoolean interrupted) {
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) executor.shutdownNow();
        } catch (InterruptedException failure) {
            interrupted.set(true);
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
