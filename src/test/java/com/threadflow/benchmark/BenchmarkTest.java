package com.threadflow.benchmark;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.net.http.*;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BenchmarkTest {
    @Test void percentilesAndEmpty() {
        assertNull(LatencyStatistics.fromNanos(List.of()).p95Ms());
        assertEquals(1.0, LatencyStatistics.fromNanos(List.of(1000000L)).p99Ms());
        long[] values = java.util.stream.LongStream.rangeClosed(1,100).toArray();
        assertEquals(95, LatencyStatistics.nearestRank(values, .95));
        assertEquals(99, LatencyStatistics.nearestRank(values, .99));
    }
    @Test void validation() {
        for (String arg : List.of("--requests=0", "--concurrency=0", "--delay-ms=-1", "--warmup-requests=-1", "--base-url=http://example.com", "--timeout-ms=0"))
            assertThrows(IllegalArgumentException.class, () -> BenchmarkConfig.parse(new String[]{arg}));
    }
    @Test void asyncImmediateFailuresDoNotRecurseOrLoseAccounting() {
        HttpClient client = mock(HttpClient.class);
        when(client.sendAsync(any(), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
            .thenReturn(CompletableFuture.failedFuture(new HttpTimeoutException("test")));
        var config = BenchmarkConfig.parse(new String[]{"--requests=10000", "--concurrency=3"});
        var result = new AsyncBenchmarkRunner(client, new ObjectMapper()).run(config);
        assertTrue(result.complete());
        assertEquals(10000, result.timeoutFailures());
        assertTrue(result.maximumObservedInFlight() <= 3);
    }
    @Test void rejectionAndMalformedResponse() {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(503);
        assertEquals(RequestResult.Outcome.REJECTED, BenchmarkSupport.response(1,System.nanoTime(),response,new ObjectMapper()).outcome());
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("{}");
        assertEquals(RequestResult.Outcome.HTTP_ERROR, BenchmarkSupport.response(1,System.nanoTime(),response,new ObjectMapper()).outcome());
    }
    @Test void duplicateIdsAreIncomplete() {
        var config = BenchmarkConfig.parse(new String[]{"--requests=2"});
        var row = new RequestResult(1,RequestResult.Outcome.SUCCESS,200,1L,0L,0L,"test",null);
        assertFalse(BenchmarkResult.create(config,List.of(row,row),100,1,false).complete());
    }
}
