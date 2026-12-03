# ThreadFlow Project Documentation

## 1. Purpose

ThreadFlow is a controlled experiment for studying concurrency and latency in a Java HTTP service. It models an API waiting for an I/O dependency and compares several ways to schedule both client requests and server work.

The central question is:

> When a request spends most of its time waiting, what changes when the wait remains on a servlet thread, moves to a dedicated executor, or becomes an asynchronous completion?

The project is deliberately small enough to explain end to end. It combines a Spring Boot server, a local Java benchmark client, correctness tests, bounded-capacity behavior, and reproducible reports.

## 2. Project scope

Included:

- Synchronous and asynchronous HTTP endpoints.
- Blocking and non-blocking wait simulations.
- Bounded server queues and explicit overload responses.
- Bounded synchronous and asynchronous benchmark clients.
- Request validation and response-integrity validation.
- Per-request evidence plus aggregate latency statistics.
- Unit and real-server integration tests.
- PowerShell automation for repeated comparisons.

Not included:

- A real database or external HTTP service.
- Production authentication, authorization, rate limiting, or deployment configuration.
- CPU, heap, GC, network, or energy profiling.
- An open-loop distributed load generator.
- A claim that the local results predict production performance.

## 3. Execution approaches

### 3.1 Synchronous baseline

Route: `GET /api/mock/sync`

The servlet thread calls `MockProcessingService.process`, which uses `Thread.sleep(delayMs)`. The servlet worker is occupied until the simulated work finishes.

This approach is simple and performed well in the local 5 ms experiment because Tomcat was configured for up to 200 threads. That does not mean it will remain the best choice for longer waits, larger concurrency, memory-constrained environments, or real dependency limits.

### 3.2 Asynchronous client only

Benchmark mode: `async-client`

The Java client uses `HttpClient.sendAsync`, a fixed 16-thread HTTP executor, and a semaphore to cap outstanding requests. It still calls the synchronous server endpoint, so the server execution model does not change.

This stage isolates client scheduling. It demonstrates that an asynchronous client alone does not guarantee lower end-to-end latency.

### 3.3 Blocking asynchronous server

Route: `GET /api/mock/async`

Spring MVC returns a `CompletableFuture`, releasing the initial servlet thread. A fixed `ThreadPoolExecutor` runs the work with:

- A configurable fixed worker count.
- An `ArrayBlockingQueue`.
- `AbortPolicy` when full.
- HTTP `503` mapping for rejected submissions.

The wait still uses `Thread.sleep`; therefore one application worker remains occupied per active request. The design isolates servlet capacity from application work but does not create non-blocking I/O.

### 3.4 Non-blocking wait simulation

Route: `GET /api/mock/nonblocking`

The request obtains a semaphore permit, then a single `ScheduledThreadPoolExecutor` tracks the requested delay. No completion worker is occupied during that wait. When the timer expires, a bounded completion executor creates the response, writes it through Servlet `AsyncContext`, and returns the permit.

The admission limit is:

```text
configured workers + configured queue capacity
```

This limit covers delayed and ready-to-complete requests. The scheduler uses an internal delayed queue, but the semaphore bounds how many tasks can enter it.

The model represents the scheduling shape of an asynchronous dependency. A real implementation would replace the timer with a genuinely asynchronous HTTP/database client.

## 4. Request lifecycle

### Synchronous request

```text
HTTP request
  → validate input
  → record received
  → servlet worker sleeps
  → build MockResponse
  → serialize response
```

### Blocking async request

```text
HTTP request
  → validate input
  → record received
  → submit to bounded application executor
      → reject with 503 if full
      → worker sleeps
      → complete CompletableFuture
  → Spring MVC dispatches response
```

### Non-blocking request

```text
HTTP request
  → validate input
  → record received
  → acquire admission permit
      → reject with 503 if full
  → start Servlet AsyncContext
  → schedule delayed completion
  → completion worker serializes and writes response
  → complete AsyncContext
  → release admission permit
```

## 5. Source-code map

| Component | Responsibility |
|---|---|
| `ThreadFlowApplication` | Spring Boot entry point |
| `MockController` | Sync, blocking async, and non-blocking endpoints |
| `HealthController` | Health endpoint |
| `MetricsController` | Blocking executor and request counters |
| `ApiExceptionHandler` | Maps invalid input to HTTP `400` |
| `ExecutorConfig` | Fixed worker pool, bounded queue, rejection policy |
| `MockProcessingService` | Blocking wait simulation and server timing |
| `NonBlockingProcessingService` | Scheduled wait, bounded admission, and completion workers |
| `ServerMetricsService` | Thread-safe cumulative counters and executor snapshot |
| `BenchmarkConfig` | CLI parsing, defaults, validation, and endpoint selection |
| `SyncBenchmarkRunner` | Bounded group of long-lived synchronous client workers |
| `AsyncBenchmarkRunner` | Semaphore-bounded `sendAsync` client |
| `BenchmarkSupport` | Response validation and failure classification |
| `BenchmarkResult` | Complete accounting and aggregate result construction |
| `LatencyStatistics` | Average, min, max, P50, P95, and P99 |
| `ReportWriter` | JSON summaries and per-request CSV files |
| `BenchmarkCli` | Warm-up, execution, reporting, and exit codes |

## 6. API contracts

### Success response

```json
{
  "requestId": 1,
  "status": "PROCESSED",
  "serverProcessingDurationMicros": 5123,
  "workerThreadName": "mock-worker-1",
  "queueWaitingDurationMicros": 42
}
```

`workerThreadName` differs by endpoint. The non-blocking implementation reports an `io-completion-*` thread. `serverProcessingDurationMicros` covers the simulated wait. For blocking async, queue waiting is time before an application worker begins. For non-blocking, it is timer lateness beyond the requested delay.

### Error behavior

| Condition | HTTP status | Code or classification |
|---|---:|---|
| Invalid `requestId` or `delayMs` | `400` | `INVALID_ARGUMENT` |
| Blocking executor full | `503` | `QUEUE_FULL` |
| Non-blocking admission full | `503` | `IO_CAPACITY_FULL` |
| Server processing failure | `500` | `PROCESSING_FAILED` |
| Client request timed out | Client classification | `TIMEOUT` |
| Connection or protocol failure | Client classification | `TRANSPORT_FAILURE` |
| Invalid success body or other non-2xx status | Client classification | `HTTP_ERROR` |

## 7. Benchmark design

### Client concurrency

The synchronous runner starts no more than the requested number of worker tasks. The asynchronous runner acquires a semaphore permit before each request and releases it on every completion path, including immediate failures. The recorded `maximumObservedInFlight` verifies the configured limit.

### Connection reuse

Each run reuses one Java `HttpClient`. Redirects remain disabled by default. Async modes use a fixed 16-thread HTTP executor, which is shut down after the run.

### Timing

Elapsed time uses `System.nanoTime`. Request latency starts after client capacity is obtained, immediately before submission, and ends after the response body completes. Time spent waiting for a client concurrency permit is intentionally excluded.

### Statistics

Percentiles use nearest rank:

```text
index = ceil(percentile × sample count) - 1
```

Only successful requests contribute to latency statistics. Failures remain visible in separate counters so a fast failure cannot improve the reported successful-response latency.

### Accounting invariant

```text
SUCCESS + HTTP_ERROR + REJECTED + TIMEOUT + TRANSPORT_FAILURE = attempted requests
```

A run is complete only when every configured request ID occurs exactly once and all terminal outcomes are accounted for. “Complete” does not itself mean “all successful”; the CLI additionally exits with code 2 if any measured request is unsuccessful.

## 8. Report schema

Every benchmark invocation writes two files.

The summary JSON contains:

- Resolved benchmark configuration.
- Completion and outcome counts.
- Total duration and successful/attempted RPS.
- Maximum observed in-flight requests.
- Successful latency statistics.

The request CSV contains:

- Request ID and terminal outcome.
- HTTP status.
- End-to-end latency.
- Server processing and queue-wait measurements, when available.
- Server worker name.
- Failure detail, when applicable.

## 9. Test coverage

The current suite contains nine tests:

- Five benchmark unit tests for percentiles, validation, immediate async failures, rejection/malformed responses, and duplicate-ID accounting.
- One non-blocking service test for asynchronous waiting, bounded capacity, permit recovery, and shutdown rejection.
- Three real-server integration tests for health/input validation, all five benchmark modes, bounded client concurrency, and saturation producing `503`.

Run:

```powershell
mvn test
```

The long 50,000-request experiment is intentionally separate from automated unit/integration tests.

## 10. Reproducibility checklist

1. Close unrelated CPU- and network-intensive applications.
2. Keep the machine on AC power and use a stable power profile.
3. Confirm the benchmark port is free.
4. Use the same Java version, workload, concurrency, delay, timeout, and worker configuration.
5. Warm every mode before measurement.
6. Run at least three trials and rotate mode order.
7. Preserve summary and request-level reports.
8. Compare throughput, P95, P99, failure counts, and queue behavior together.
9. Repeat the whole session to detect host-load sensitivity.

## 11. Production adaptation

To turn the experiment into production evidence:

1. Replace the scheduler with the actual async dependency client or reactive driver.
2. Set HTTP/database connection limits explicitly and align admission control with them.
3. Propagate deadlines and cancellation to the dependency.
4. Add retry budgets only for safe, idempotent operations; prevent retry storms.
5. Export Micrometer latency histograms, executor saturation, dependency timing, and rejection counts.
6. Capture CPU, allocation, heap, GC, and context-switch data.
7. Use a separate load-generator host and both closed-loop and open-loop workloads.
8. Test realistic response sizes, error rates, traffic bursts, and dependency slowdown.
9. Define SLO-based acceptance gates before choosing a concurrency model.

## 12. Known limitations

- Windows timer and sleep resolution affect a 5 ms experiment.
- Client and server share one host and compete for CPU and networking resources.
- The workload is closed-loop, so a slow server reduces offered request rate.
- A scheduled timer is not a database or HTTP client.
- The sync baseline and async-server modes do not have identical worker limits.
- Cumulative server metrics include warm-up traffic, while measured client reports exclude it.
- Response writing may briefly occupy a completion worker even though the simulated dependency wait does not.

## 13. Ownership

- Gideon Samuel (Intern @Growfin.ai)
