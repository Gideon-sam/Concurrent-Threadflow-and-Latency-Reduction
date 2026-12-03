package com.threadflow.controller;

import com.threadflow.dto.ErrorResponse;
import com.threadflow.dto.MockResponse;
import com.threadflow.service.MockProcessingService;
import com.threadflow.service.ServerMetricsService;
import com.threadflow.service.NonBlockingProcessingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;

@RestController
@RequestMapping("/api/mock")
public class MockController {
    private final MockProcessingService processingService;
    private final ServerMetricsService metrics;
    private final ThreadPoolExecutor executor;
    private final int maxDelayMs;
    private final NonBlockingProcessingService nonBlocking;
    private final ObjectMapper mapper;

    public MockController(
            MockProcessingService processingService,
            ServerMetricsService metrics,
            NonBlockingProcessingService nonBlocking,
            ObjectMapper mapper,
            @Qualifier("mockProcessingExecutor") ThreadPoolExecutor executor,
            @Value("${threadflow.max-delay-ms:5000}") int maxDelayMs) {
        this.processingService = processingService;
        this.metrics = metrics;
        this.nonBlocking = nonBlocking;
        this.mapper = mapper;
        this.executor = executor;
        this.maxDelayMs = maxDelayMs;
    }

    @GetMapping("/sync")
    public ResponseEntity<?> synchronous(
            @RequestParam long requestId,
            @RequestParam(defaultValue = "5") int delayMs) {
        validate(requestId, delayMs);
        metrics.recordReceived();
        return ResponseEntity.ok(processingService.process(requestId, delayMs, 0L));
    }

    @GetMapping("/async")
    public CompletableFuture<ResponseEntity<?>> asynchronous(
            @RequestParam long requestId,
            @RequestParam(defaultValue = "5") int delayMs) {
        validate(requestId, delayMs);
        metrics.recordReceived();
        long enqueuedAt = System.nanoTime();
        CompletableFuture<ResponseEntity<?>> response = new CompletableFuture<>();
        try {
            executor.execute(() -> {
                try {
                    MockResponse result = processingService.process(requestId, delayMs, enqueuedAt);
                    response.complete(ResponseEntity.ok(result));
                } catch (RuntimeException failure) {
                    response.complete(ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .body(ErrorResponse.of("PROCESSING_FAILED", failure.getMessage())));
                }
            });
        } catch (RejectedExecutionException rejected) {
            metrics.recordRejected();
            response.complete(ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(ErrorResponse.of("QUEUE_FULL", "The async processing queue is full")));
        }
        return response;
    }

    @GetMapping("/nonblocking/metrics")
    public java.util.Map<String, Integer> nonBlockingMetrics() {
        return nonBlocking.snapshot();
    }

    @GetMapping("/nonblocking")
    public void nonBlocking(
            @RequestParam long requestId, @RequestParam(defaultValue = "5") int delayMs,
            HttpServletRequest request, HttpServletResponse response) throws IOException {
        validate(requestId, delayMs);
        metrics.recordReceived();
        CompletableFuture<MockResponse> processing;
        try {
            processing = nonBlocking.process(requestId, delayMs);
        } catch (RejectedExecutionException rejected) {
            metrics.recordRejected();
            response.setStatus(503);
            response.setContentType("application/json");
            mapper.writeValue(response.getOutputStream(),
                    ErrorResponse.of("IO_CAPACITY_FULL", "The non-blocking I/O capacity is full"));
            return;
        }
        // Complete the small JSON response directly; no second MVC dispatch is required.
        var context = request.startAsync();
        context.setTimeout(10_000);
        processing.whenComplete((result, failure) -> {
            try {
                var output = (HttpServletResponse) context.getResponse();
                output.setContentType("application/json");
                output.setStatus(failure == null ? 200 : 500);
                byte[] body = mapper.writeValueAsBytes(failure == null ? result
                        : ErrorResponse.of("PROCESSING_FAILED", "I/O completion failed"));
                output.setContentLength(body.length);
                output.getOutputStream().write(body);
            } catch (IOException disconnected) {
                // Client records a transport failure if it cannot receive a complete body.
            } finally {
                context.complete();
            }
        });
    }

    private void validate(long requestId, int delayMs) {
        if (requestId < 1) {
            throw new IllegalArgumentException("requestId must be positive");
        }
        if (delayMs < 0 || delayMs > maxDelayMs) {
            throw new IllegalArgumentException("delayMs must be between 0 and " + maxDelayMs);
        }
    }
}
