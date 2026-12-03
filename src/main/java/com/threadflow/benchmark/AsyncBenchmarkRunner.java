package com.threadflow.benchmark;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class AsyncBenchmarkRunner implements AutoCloseable {
    private final HttpClient client;
    private final ObjectMapper mapper;
    private final java.util.concurrent.ExecutorService httpExecutor;

    public AsyncBenchmarkRunner(BenchmarkConfig config) {
        var sequence = new AtomicInteger();
        httpExecutor = java.util.concurrent.Executors.newFixedThreadPool(16, task -> {
            var thread = new Thread(task, "http-client-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        client = HttpClient.newBuilder()
                .connectTimeout(config.timeout())
                .version(HttpClient.Version.HTTP_1_1)
                .executor(httpExecutor)
                .build();
        mapper = new ObjectMapper();
    }

    AsyncBenchmarkRunner(HttpClient client, ObjectMapper mapper) {
        this.client = client;
        this.mapper = mapper;
        this.httpExecutor = null;
    }

    public BenchmarkResult run(BenchmarkConfig config) {
        var results = new ConcurrentLinkedQueue<RequestResult>();
        var permits = new java.util.concurrent.Semaphore(config.concurrency());
        var active = new AtomicInteger();
        var maximum = new AtomicInteger();
        boolean interrupted = false;
        long benchmarkStarted = System.nanoTime();
        for (int id = 1; id <= config.requests(); id++) {
            try { permits.acquire(); }
            catch (InterruptedException failure) { interrupted = true; break; }
            final int requestId = id;
            long started = System.nanoTime();
            maximum.accumulateAndGet(active.incrementAndGet(), Math::max);
            try {
                var request = HttpRequest.newBuilder(config.requestUri(id)).timeout(config.timeout()).GET().build();
                client.sendAsync(request, HttpResponse.BodyHandlers.ofString()).whenComplete((response, failure) -> {
                    try {
                        results.add(failure == null ? BenchmarkSupport.response(requestId, started, response, mapper)
                                : BenchmarkSupport.failure(requestId, started, failure));
                    } catch (Exception unexpected) {
                        results.add(BenchmarkSupport.failure(requestId, started, unexpected));
                    } finally { active.decrementAndGet(); permits.release(); }
                });
            } catch (Exception failure) {
                results.add(BenchmarkSupport.failure(id, started, failure));
                active.decrementAndGet(); permits.release();
            }
        }
        for (;;) {
            try { permits.acquire(config.concurrency()); break; }
            catch (InterruptedException failure) { interrupted = true; }
        }
        var result = BenchmarkResult.create(config, new ArrayList<>(results),
                System.nanoTime() - benchmarkStarted, maximum.get(), interrupted);
        if (interrupted) Thread.currentThread().interrupt();
        return result;
    }

    @Override public void close() {
        if (httpExecutor != null) httpExecutor.shutdown();
    }
}
