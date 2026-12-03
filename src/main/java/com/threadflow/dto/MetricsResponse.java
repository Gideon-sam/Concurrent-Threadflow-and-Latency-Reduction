package com.threadflow.dto;

public record MetricsResponse(
        long totalReceivedRequests,
        long successfulRequests,
        long rejectedRequests,
        int activeExecutorWorkers,
        int configuredPoolSize,
        int currentQueueSize,
        long completedTasks) {
}
