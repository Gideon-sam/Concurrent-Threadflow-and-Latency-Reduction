package com.threadflow.benchmark;

import java.io.IOException;
import java.util.Locale;

public final class BenchmarkCli {
    private BenchmarkCli() {
    }

    public static void main(String[] args) {
        try {
            BenchmarkConfig config = BenchmarkConfig.parse(args);
            System.out.printf("Starting %s: requests=%d concurrency=%d delayMs=%d target=%s%n",
                    config.mode().cliName(), config.requests(), config.concurrency(), config.delayMs(), config.baseUrl());
            var async = config.asynchronousClient() ? new AsyncBenchmarkRunner(config) : null;
            var sync = config.asynchronousClient() ? null : new SyncBenchmarkRunner(config);
            BenchmarkResult result;
            try {
                if (config.warmupRequests() > 0) {
                    var warmup = new BenchmarkConfig(config.mode(), config.warmupRequests(), config.concurrency(),
                            config.delayMs(), 0, config.timeout(), config.baseUrl(), config.reportsDirectory());
                    var warmed = async != null ? async.run(warmup) : sync.run(warmup);
                    if (!warmed.complete() || warmed.successfulRequests() != warmup.requests()) {
                        throw new IllegalArgumentException("Warm-up failed; check server health/capacity");
                    }
                    System.out.printf("Warm-up complete: %d requests (excluded from measurement)%n", warmup.requests());
                }
                result = async != null ? async.run(config) : sync.run(config);
            } finally {
                if (async != null) async.close();
            }
            ReportWriter.ReportFiles files = new ReportWriter().write(result);
            print(result, files);
            if (!result.complete() || result.successfulRequests() != config.requests()) System.exit(2);
        } catch (IllegalArgumentException invalid) {
            System.err.println("Invalid benchmark configuration: " + invalid.getMessage());
            System.exit(2);
        } catch (IOException reportFailure) {
            System.err.println("Benchmark completed but reports could not be written: " + reportFailure.getMessage());
            System.exit(3);
        }
    }

    private static void print(BenchmarkResult result, ReportWriter.ReportFiles files) {
        LatencyStatistics latency = result.successfulLatency();
        System.out.printf(Locale.ROOT,
                "Complete=%s attempted=%d success=%d httpErrors=%d rejected=%d timeouts=%d transport=%d%n"
                        + "Duration=%.3fs successRps=%.2f attemptedRps=%.2f maxInFlight=%d%n"
                        + "Successful latency ms: avg=%s min=%s p50=%s p95=%s p99=%s max=%s%n"
                        + "JSON: %s%nCSV:  %s%n",
                result.complete(), result.attemptedRequests(), result.successfulRequests(), result.httpErrors(),
                result.rejectedRequests(), result.timeoutFailures(), result.transportFailures(),
                result.totalDurationSeconds(), result.successfulRequestsPerSecond(), result.attemptedRequestsPerSecond(),
                result.maximumObservedInFlight(), format(latency.averageMs()), format(latency.minimumMs()),
                format(latency.p50Ms()), format(latency.p95Ms()), format(latency.p99Ms()), format(latency.maximumMs()),
                files.jsonSummary(), files.requestCsv());
    }

    private static String format(Double value) {
        return value == null ? "n/a" : String.format(Locale.ROOT, "%.3f", value);
    }
}
