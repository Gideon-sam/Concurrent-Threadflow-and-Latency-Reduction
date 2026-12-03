package com.threadflow.benchmark;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.threadflow.dto.MockResponse;

import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.CompletionException;

final class BenchmarkSupport {
    private BenchmarkSupport() {
    }

    static RequestResult response(long requestId, long startedNanos, HttpResponse<String> response, ObjectMapper mapper) {
        long latency = System.nanoTime() - startedNanos;
        int status = response.statusCode();
        if (status >= 200 && status < 300) {
            try {
                MockResponse body = mapper.readValue(response.body(), MockResponse.class);
                if (body.requestId() != requestId || !"PROCESSED".equals(body.status()) || body.workerThreadName() == null) {
                    return new RequestResult(requestId, RequestResult.Outcome.HTTP_ERROR, status, latency,
                            null, null, null, "Response requestId did not match");
                }
                return new RequestResult(requestId, RequestResult.Outcome.SUCCESS, status, latency,
                        body.serverProcessingDurationMicros(), body.queueWaitingDurationMicros(),
                        body.workerThreadName(), null);
            } catch (Exception invalidBody) {
                return new RequestResult(requestId, RequestResult.Outcome.HTTP_ERROR, status, latency,
                        null, null, null, "Invalid success response: " + invalidBody.getMessage());
            }
        }
        RequestResult.Outcome outcome = status == 503
                ? RequestResult.Outcome.REJECTED
                : RequestResult.Outcome.HTTP_ERROR;
        return new RequestResult(requestId, outcome, status, latency, null, null, null,
                "HTTP " + status);
    }

    static RequestResult failure(long requestId, long startedNanos, Throwable failure) {
        Throwable cause = unwrap(failure);
        RequestResult.Outcome outcome = cause instanceof HttpTimeoutException
                ? RequestResult.Outcome.TIMEOUT
                : RequestResult.Outcome.TRANSPORT_FAILURE;
        return new RequestResult(requestId, outcome, 0, System.nanoTime() - startedNanos,
                null, null, null, cause.getClass().getSimpleName() + ": " + cause.getMessage());
    }

    private static Throwable unwrap(Throwable failure) {
        Throwable current = failure;
        while ((current instanceof CompletionException || current instanceof java.util.concurrent.ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }
}
