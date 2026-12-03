package com.threadflow.benchmark;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

public class ReportWriter {
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");
    private final ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    public ReportFiles write(BenchmarkResult result) throws IOException {
        Files.createDirectories(result.config().reportsDirectory());
        String prefix = FILE_TIME.format(LocalDateTime.now()) + "-" + result.config().mode().cliName();
        Path json = result.config().reportsDirectory().resolve(prefix + "-summary.json");
        Path csv = result.config().reportsDirectory().resolve(prefix + "-requests.csv");
        mapper.writeValue(json.toFile(), summary(result));
        writeCsv(csv, result);
        return new ReportFiles(json.toAbsolutePath(), csv.toAbsolutePath());
    }

    private static Map<String, Object> summary(BenchmarkResult result) {
        Map<String, Object> configuration = new LinkedHashMap<>();
        configuration.put("mode", result.config().mode().cliName());
        configuration.put("requests", result.config().requests());
        configuration.put("concurrency", result.config().concurrency());
        configuration.put("delayMs", result.config().delayMs());
        configuration.put("warmupRequests", result.config().warmupRequests());
        configuration.put("timeoutMs", result.config().timeout().toMillis());
        configuration.put("baseUrl", result.config().baseUrl().toString());

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("configuration", configuration);
        report.put("complete", result.complete());
        report.put("attemptedRequests", result.attemptedRequests());
        report.put("successfulRequests", result.successfulRequests());
        report.put("httpErrors", result.httpErrors());
        report.put("rejectedRequests", result.rejectedRequests());
        report.put("timeoutFailures", result.timeoutFailures());
        report.put("transportFailures", result.transportFailures());
        report.put("successfulLatency", result.successfulLatency());
        report.put("totalDurationSeconds", result.totalDurationSeconds());
        report.put("successfulRequestsPerSecond", result.successfulRequestsPerSecond());
        report.put("attemptedRequestsPerSecond", result.attemptedRequestsPerSecond());
        report.put("maximumObservedInFlight", result.maximumObservedInFlight());
        return report;
    }

    private static void writeCsv(Path path, BenchmarkResult result) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            writer.write("request_id,outcome,http_status,latency_ms,server_processing_us,queue_wait_us,server_worker,error");
            writer.newLine();
            for (RequestResult request : result.requestResults()) {
                writer.write(request.requestId() + "," + request.outcome() + "," + request.httpStatus() + ","
                        + (request.latencyNanos() / 1_000_000.0) + ","
                        + nullable(request.serverProcessingDurationMicros()) + ","
                        + nullable(request.queueWaitingDurationMicros()) + ","
                        + csv(request.serverWorkerThread()) + "," + csv(request.error()));
                writer.newLine();
            }
        }
    }

    private static String nullable(Object value) {
        return value == null ? "" : value.toString();
    }

    private static String csv(String value) {
        if (value == null) return "";
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    public record ReportFiles(Path jsonSummary, Path requestCsv) {
    }
}
