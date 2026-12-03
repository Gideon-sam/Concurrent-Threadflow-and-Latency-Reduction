package com.threadflow.benchmark;

public record RequestResult(
        long requestId,
        Outcome outcome,
        int httpStatus,
        long latencyNanos,
        Long serverProcessingDurationMicros,
        Long queueWaitingDurationMicros,
        String serverWorkerThread,
        String error) {

    public enum Outcome {
        SUCCESS,
        HTTP_ERROR,
        REJECTED,
        TIMEOUT,
        TRANSPORT_FAILURE
    }
}
