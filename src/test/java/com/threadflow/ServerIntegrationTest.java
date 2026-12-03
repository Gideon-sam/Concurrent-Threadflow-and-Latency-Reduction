package com.threadflow;

import com.threadflow.benchmark.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import java.net.URI;
import java.net.http.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties={"threadflow.executor.workers=1","threadflow.executor.queue-capacity=4","debug=false","logging.level.org.springframework=INFO"})
class ServerIntegrationTest {
    @LocalServerPort int port;
    private HttpResponse<String> get(String path) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:"+port+path)).build(), HttpResponse.BodyHandlers.ofString());
    }
    @Test void healthAndValidation() throws Exception {
        assertTrue(get("/api/health").body().contains("UP"));
        assertEquals(400,get("/api/mock/sync?requestId=0").statusCode());
        assertEquals(400,get("/api/mock/async?requestId=1&delayMs=-1").statusCode());
        assertEquals(400,get("/api/mock/nonblocking?requestId=1&delayMs=-1").statusCode());
    }
    @Test void endpointsAndBoundedConcurrency() {
        for (String mode : new String[]{"baseline","async-client","async-server","tuned-server","optimized-server"}) {
            var config=BenchmarkConfig.parse(new String[]{"--mode="+mode,"--requests=30","--concurrency=2","--base-url=http://localhost:"+port});
            BenchmarkResult result;
            if (config.asynchronousClient()) {
                try (var runner = new AsyncBenchmarkRunner(config)) { result = runner.run(config); }
            } else { result = new SyncBenchmarkRunner(config).run(config); }
            assertTrue(result.complete());
            assertEquals(30,result.successfulRequests());
            assertTrue(result.maximumObservedInFlight()<=2);
        }
    }
    @Test void saturationProduces503() {
        for (String mode : new String[]{"async-server", "optimized-server"}) {
        var config=BenchmarkConfig.parse(new String[]{"--mode="+mode,"--requests=50","--concurrency=20","--delay-ms=100","--base-url=http://localhost:"+port});
        BenchmarkResult result;
        try (var runner = new AsyncBenchmarkRunner(config)) { result = runner.run(config); }
        assertTrue(result.complete());
        assertTrue(result.rejectedRequests()>0);
        assertEquals(50,result.successfulRequests()+result.rejectedRequests());
        }
    }
}
