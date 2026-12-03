package com.threadflow.dto;

public record MockResponse(
        long requestId,
        String status,
        long serverProcessingDurationMicros,
        String workerThreadName,
        long queueWaitingDurationMicros) {
}
