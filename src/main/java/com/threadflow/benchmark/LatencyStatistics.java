package com.threadflow.benchmark;

import java.util.List;

public record LatencyStatistics(
        Double averageMs,
        Double minimumMs,
        Double maximumMs,
        Double p50Ms,
        Double p95Ms,
        Double p99Ms) {

    public static LatencyStatistics fromNanos(List<Long> values) {
        if (values.isEmpty()) return new LatencyStatistics(null, null, null, null, null, null);
        long[] sorted = values.stream().mapToLong(Long::longValue).sorted().toArray();
        double average = values.stream().mapToDouble(Long::doubleValue).average().orElse(0.0) / 1_000_000.0;
        return new LatencyStatistics(
                average,
                toMillis(sorted[0]),
                toMillis(sorted[sorted.length - 1]),
                toMillis(nearestRank(sorted, 0.50)),
                toMillis(nearestRank(sorted, 0.95)),
                toMillis(nearestRank(sorted, 0.99)));
    }

    static long nearestRank(long[] sortedValues, double percentile) {
        if (sortedValues.length == 0) throw new IllegalArgumentException("Cannot calculate a percentile of an empty collection");
        if (percentile <= 0.0 || percentile > 1.0) throw new IllegalArgumentException("Percentile must be in (0, 1]");
        int index = (int) Math.ceil(percentile * sortedValues.length) - 1;
        return sortedValues[index];
    }

    private static double toMillis(long nanos) {
        return nanos / 1_000_000.0;
    }
}
