package com.threadflow;

import com.threadflow.service.NonBlockingProcessingService;
import com.threadflow.service.ServerMetricsService;
import org.junit.jupiter.api.Test;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NonBlockingProcessingTest {
    @Test void waitIsAsynchronousBoundedAndCapacityRecovers() throws Exception {
        var metrics = mock(ServerMetricsService.class);
        var service = new NonBlockingProcessingService(metrics, 1, 1);
        try {
            var first = service.process(1, 250);
            var second = service.process(2, 250);
            assertFalse(first.isDone());
            assertFalse(second.isDone());
            assertEquals(2, service.snapshot().get("outstandingRequests"));
            assertThrows(RejectedExecutionException.class, () -> service.process(3, 250));
            var response = first.get(3, TimeUnit.SECONDS);
            second.get(3, TimeUnit.SECONDS);
            assertEquals(1, response.requestId());
            assertTrue(response.serverProcessingDurationMicros() >= 250_000);
            assertTrue(response.workerThreadName().startsWith("io-completion-"));
            // Completion is published before the finally block releases the permit.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (service.snapshot().get("outstandingRequests") != 0 && System.nanoTime() < deadline) {
                Thread.yield();
            }
            assertEquals(0, service.snapshot().get("outstandingRequests"));
            assertEquals(4, service.process(4, 0).get(3, TimeUnit.SECONDS).requestId());
            verify(metrics, times(3)).recordSuccessful();
        } finally {
            service.close();
        }
        assertThrows(RejectedExecutionException.class, () -> service.process(5, 0));
        assertEquals(0, service.snapshot().get("outstandingRequests"));
    }
}
