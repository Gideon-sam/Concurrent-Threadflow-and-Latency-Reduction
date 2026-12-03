package com.threadflow.benchmark;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

public record BenchmarkConfig(
        Mode mode,
        int requests,
        int concurrency,
        int delayMs,
        int warmupRequests,
        Duration timeout,
        URI baseUrl,
        Path reportsDirectory) {

    public static final int MAX_REQUESTS = 1_000_000;
    public static final int MAX_CONCURRENCY = 1_000;
    public static final int MAX_DELAY_MS = 5_000;

    public BenchmarkConfig {
        if (mode == null) throw new IllegalArgumentException("mode is required");
        if (warmupRequests < 0 || warmupRequests > MAX_REQUESTS) {
            throw new IllegalArgumentException("warmup-requests must be between 0 and " + MAX_REQUESTS);
        }
        if (requests < 1 || requests > MAX_REQUESTS) {
            throw new IllegalArgumentException("requests must be between 1 and " + MAX_REQUESTS);
        }
        if (concurrency < 1 || concurrency > MAX_CONCURRENCY) {
            throw new IllegalArgumentException("concurrency must be between 1 and " + MAX_CONCURRENCY);
        }
        if (delayMs < 0 || delayMs > MAX_DELAY_MS) {
            throw new IllegalArgumentException("delay-ms must be between 0 and " + MAX_DELAY_MS);
        }
        if (timeout == null || timeout.toMillis() < 1 || timeout.toMillis() > 300000) {
            throw new IllegalArgumentException("timeout-ms must be between 1 and 300000");
        }
        validateLocalUrl(baseUrl);
        if (reportsDirectory == null) throw new IllegalArgumentException("reports directory is required");
    }

    public static BenchmarkConfig parse(String[] args) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String argument : args) {
            if (!argument.startsWith("--") || !argument.contains("=")) {
                throw new IllegalArgumentException("Arguments must use --name=value format: " + argument);
            }
            String[] pair = argument.substring(2).split("=", 2);
            if (values.put(pair[0], pair[1]) != null) {
                throw new IllegalArgumentException("Duplicate argument: --" + pair[0]);
            }
        }
        for (String key : values.keySet()) {
            if (!java.util.Set.of("mode", "requests", "concurrency", "delay-ms", "warmup-requests", "timeout-ms", "base-url", "reports-dir").contains(key)) {
                throw new IllegalArgumentException("Unknown argument: --" + key);
            }
        }
        return new BenchmarkConfig(
                Mode.parse(values.getOrDefault("mode", "baseline")),
                integer(values, "requests", 50_000),
                integer(values, "concurrency", 100),
                integer(values, "delay-ms", 5),
                integer(values, "warmup-requests", 0),
                Duration.ofMillis(integer(values, "timeout-ms", 10_000)),
                URI.create(values.getOrDefault("base-url", "http://localhost:8080")),
                Path.of(values.getOrDefault("reports-dir", "reports")));
    }

    public URI requestUri(long requestId) {
        String path = mode == Mode.OPTIMIZED_SERVER ? "/api/mock/nonblocking"
                : mode == Mode.BASELINE || mode == Mode.ASYNC_CLIENT ? "/api/mock/sync" : "/api/mock/async";
        return baseUrl.resolve(path + "?requestId=" + requestId + "&delayMs=" + delayMs);
    }

    public boolean asynchronousClient() {
        return mode != Mode.BASELINE;
    }

    private static int integer(Map<String, String> values, String key, int fallback) {
        try {
            return Integer.parseInt(values.getOrDefault(key, Integer.toString(fallback)));
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("--" + key + " must be an integer", invalid);
        }
    }

    private static void validateLocalUrl(URI uri) {
        if (uri == null || !"http".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("base-url must use http");
        }
        String host = uri.getHost();
        if (!("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host))) {
            throw new IllegalArgumentException("Remote targets are disabled; use localhost or 127.0.0.1");
        }
        if (uri.getQuery() != null || uri.getFragment() != null || (uri.getPath() != null && !uri.getPath().isBlank() && !"/".equals(uri.getPath()))) {
            throw new IllegalArgumentException("base-url must not contain a path, query, or fragment");
        }
    }

    public enum Mode {
        BASELINE("baseline"),
        ASYNC_CLIENT("async-client"),
        ASYNC_SERVER("async-server"),
        TUNED_SERVER("tuned-server"),
        OPTIMIZED_SERVER("optimized-server");

        private final String cliName;

        Mode(String cliName) {
            this.cliName = cliName;
        }

        public String cliName() {
            return cliName;
        }

        static Mode parse(String value) {
            for (Mode mode : values()) {
                if (mode.cliName.equalsIgnoreCase(value)) return mode;
            }
            throw new IllegalArgumentException("mode must be baseline, async-client, async-server, tuned-server, or optimized-server");
        }
    }
}
