package com.threadflow.benchmark;

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public record BenchmarkResult(
        BenchmarkConfig config,
        List<RequestResult> requestResults,
        boolean complete,
        int attemptedRequests,
        int successfulRequests,
        int httpErrors,
        int rejectedRequests,
        int timeoutFailures,
        int transportFailures,
        LatencyStatistics successfulLatency,
        double totalDurationSeconds,
        double successfulRequestsPerSecond,
        double attemptedRequestsPerSecond,
        int maximumObservedInFlight) {

    public static BenchmarkResult create(
            BenchmarkConfig config,
            List<RequestResult> rawResults,
            long durationNanos,
            int maximumObservedInFlight,
            boolean externallyInterrupted) {
        List<RequestResult> results = rawResults.stream()
                .sorted(Comparator.comparingLong(RequestResult::requestId))
                .toList();
        int successful = count(results, RequestResult.Outcome.SUCCESS);
        int httpErrors = count(results, RequestResult.Outcome.HTTP_ERROR);
        int rejected = count(results, RequestResult.Outcome.REJECTED);
        int timeouts = count(results, RequestResult.Outcome.TIMEOUT);
        int transport = count(results, RequestResult.Outcome.TRANSPORT_FAILURE);
        int accounted = successful + httpErrors + rejected + timeouts + transport;
        Set<Long> uniqueIds = results.stream().map(RequestResult::requestId).collect(Collectors.toSet());
        boolean idsValid = uniqueIds.size() == config.requests()
                && uniqueIds.stream().allMatch(id -> id >= 1 && id <= config.requests());
        boolean complete = !externallyInterrupted
                && results.size() == config.requests()
                && accounted == config.requests()
                && idsValid;
        double durationSeconds = durationNanos / 1_000_000_000.0;
        LatencyStatistics latency = LatencyStatistics.fromNanos(results.stream()
                .filter(result -> result.outcome() == RequestResult.Outcome.SUCCESS)
                .map(RequestResult::latencyNanos)
                .toList());
        return new BenchmarkResult(
                config,
                results,
                complete,
                results.size(),
                successful,
                httpErrors,
                rejected,
                timeouts,
                transport,
                latency,
                durationSeconds,
                durationSeconds == 0 ? 0 : successful / durationSeconds,
                durationSeconds == 0 ? 0 : results.size() / durationSeconds,
                maximumObservedInFlight);
    }

    private static int count(List<RequestResult> results, RequestResult.Outcome outcome) {
        return (int) results.stream().filter(result -> result.outcome() == outcome).count();
    }
}
