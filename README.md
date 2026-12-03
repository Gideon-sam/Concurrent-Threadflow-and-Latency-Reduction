# Concurrent ThreadFlow and Latency Reduction

ThreadFlow is a Spring Boot concurrency lab for measuring how client scheduling, server-side offloading, executor sizing, and non-blocking I/O simulation affect HTTP throughput and tail latency.

The project uses a controlled local workload: each API call waits for a configurable duration (5 ms by default), and the benchmark records every request. It is intended for learning, capacity-planning discussions, and reproducible demonstrations—not as a production framework or a claim about a real Growfin.ai workload.

## Highlights

- Five benchmark modes covering synchronous, asynchronous-client, blocking async-server, tuned-server, and non-blocking-server approaches.
- Bounded client concurrency and bounded server admission; overload is reported as HTTP `503` instead of silently growing queues.
- Per-request CSV evidence and machine-readable JSON summaries.
- Correctness checks for response identity, request accounting, timeouts, rejection, malformed responses, and concurrency limits.
- Nine passing JUnit/Mockito tests, including real HTTP integration and overload tests.
- Repeatable PowerShell workflows for stage comparison and three-trial latency verification.

## Verified result summary

The following table reports the medians from a verified three-trial run on 3 December 2026. Each mode processed 50,000 measured requests after 5,000 warm-up requests, at concurrency 100 and a 5 ms simulated wait. All 450,000 measured requests completed successfully. The server used 32 application workers with queue capacity 500 for the two async-server modes.

| Status | Approach | Execution model | Median RPS | Median P95 | Median P99 | Result |
|---|---|---|---:|---:|---:|---|
| Tested | Baseline | Blocking client → synchronous servlet endpoint | 9,521.97 | 15.837 ms | **22.966 ms** | Best local P99; Tomcat had up to 200 servlet threads |
| Tested | Blocking async server | Async client → `CompletableFuture` endpoint; one application worker remains blocked during each wait | 5,142.00 | 23.288 ms | 31.436 ms | Reference server-offload design |
| Tested | Non-blocking wait | Async client → scheduled completion; no application worker is parked during the simulated wait | **6,098.65** | **19.843 ms** | 31.767 ms | 18.6% more throughput and 14.8% lower P95 than blocking async; P99 was 1.1% higher in this session |
| Proposed | Real async dependency | Replace the timer simulation with a production async HTTP/database client | TBD | TBD | TBD | Must be tested with real dependency and connection-pool limits |
| Proposed | Production observability | Add Micrometer histograms, traces, CPU, memory, GC, and saturation metrics | TBD | TBD | TBD | Required before a production conclusion |

The result is deliberately presented without a blanket “async is faster” claim. With this short artificial wait, the synchronous baseline performed best because Tomcat could use a much larger servlet pool. The non-blocking implementation improved throughput and P95 versus the comparable 32-worker blocking async design, but its P99 result varied between sessions. See [Benchmark results](docs/BENCHMARK_RESULTS.md) for the full interpretation and limitations.

## Architecture

```mermaid
flowchart LR
    CLI[Benchmark CLI] --> Gate[Bounded client concurrency]
    Gate --> HTTP[Reusable Java HttpClient]
    HTTP --> Sync[Sync endpoint]
    Sync --> Servlet[Tomcat servlet worker waits]
    HTTP --> Async[Blocking async endpoint]
    Async --> BoundedQueue[Bounded application queue]
    BoundedQueue --> Workers[Application workers wait]
    HTTP --> NB[Non-blocking endpoint]
    NB --> Admission[Semaphore admission limit]
    Admission --> Timer[Single timer thread]
    Timer --> Completion[Bounded completion workers]
    Completion --> Response[Direct async response]
    Servlet --> Reports[JSON summary + request CSV]
    Workers --> Reports
    Response --> Reports
```

The sync endpoint holds a servlet thread during `Thread.sleep`. The blocking async endpoint releases the servlet thread but moves the same blocking wait to a bounded application executor. The non-blocking endpoint schedules the simulated I/O completion, so workers are used only when a response is ready. Both async designs cap outstanding work and reject overload.

## Technology

- Java 17+
- Spring Boot 3.4.1
- Maven
- JUnit 5 and Mockito
- Java `HttpClient`
- PowerShell 5.1+ for automation scripts

## Quick start

### Prerequisites

Confirm Java 17 or later and Maven are available:

```powershell
java -version
mvn -version
```

### Clone, test, and start

```powershell
git clone https://github.com/Gideon-sam/Concurrent-Threadflow-and-Latency-Reduction.git
Set-Location Concurrent-Threadflow-and-Latency-Reduction
mvn test
mvn spring-boot:run
```

The application starts at `http://localhost:8080`. In another terminal:

```powershell
Invoke-RestMethod http://localhost:8080/api/health
Invoke-RestMethod 'http://localhost:8080/api/mock/sync?requestId=1&delayMs=5'
Invoke-RestMethod 'http://localhost:8080/api/mock/async?requestId=2&delayMs=5'
Invoke-RestMethod 'http://localhost:8080/api/mock/nonblocking?requestId=3&delayMs=5'
```

Expected health response: `status = UP`. Stop the server with `Ctrl+C`.

### Package and run the JAR

```powershell
mvn clean package
java -jar target/threadflow-1.0.0.jar
```

To use another port or executor configuration:

```powershell
java -jar target/threadflow-1.0.0.jar `
  --server.port=18080 `
  --threadflow.executor.workers=32 `
  --threadflow.executor.queue-capacity=500 `
  --debug=false
```

## Run the benchmarks

Start the application first, then run a smoke benchmark in a second terminal:

```powershell
mvn exec:java `
  '-Dexec.mainClass=com.threadflow.benchmark.BenchmarkCli' `
  '-Dexec.args=--mode=baseline --requests=100 --concurrency=10'
```

Run any supported mode using `baseline`, `async-client`, `async-server`, `tuned-server`, or `optimized-server`:

```powershell
mvn exec:java `
  '-Dexec.mainClass=com.threadflow.benchmark.BenchmarkCli' `
  '-Dexec.args=--mode=optimized-server --requests=50000 --concurrency=100 --delay-ms=5 --warmup-requests=5000 --timeout-ms=10000 --reports-dir=reports/manual'
```

The CLI only permits `localhost` and `127.0.0.1` targets. A run exits non-zero if accounting is incomplete or any request fails.

### Automated verified comparison

The recommended demonstration builds the JAR, runs all tests, starts an isolated server on port 18082, warms each mode, rotates run order, and executes three trials:

```powershell
& ./scripts/Verify-Latency.ps1
```

It creates `reports/latency-<timestamp>/` containing:

- `verification.json` — medians, target evaluation, and success status.
- `comparison.csv` — one summary row per mode and trial.
- `*-summary.json` — configuration, accounting, RPS, and latency statistics.
- `*-requests.csv` — one row for every measured request.
- Server configuration and logs.

The default success gate requires complete, failure-free accounting and an optimized median P99 at or below 83.29 ms. `P99Improved` separately records whether the optimized mode beat the blocking async mode in that session; it is reported rather than forced, because latency is sensitive to host load.

For a fast workflow check that is not suitable for a performance claim:

```powershell
& ./scripts/Verify-Latency.ps1 -Requests 1000 -WarmupRequests 500 -Trials 1
```

To reproduce all stages and executor sizes:

```powershell
& ./scripts/Compare-Stages.ps1
```

If local script execution is blocked, use `Set-ExecutionPolicy -Scope Process Bypass` in that terminal. If a default port is occupied, pass `-Port 18083`.

## API reference

| Method | Endpoint | Purpose |
|---|---|---|
| `GET` | `/api/health` | Liveness check |
| `GET` | `/api/mock/sync?requestId=1&delayMs=5` | Synchronous blocking processing |
| `GET` | `/api/mock/async?requestId=1&delayMs=5` | Blocking work on a bounded application executor |
| `GET` | `/api/mock/nonblocking?requestId=1&delayMs=5` | Scheduled, non-blocking wait with bounded admission |
| `GET` | `/api/mock/metrics` | Blocking executor and cumulative request metrics |
| `GET` | `/api/mock/nonblocking/metrics` | Non-blocking scheduler, completion workers, and admission metrics |

`requestId` must be positive. `delayMs` must be between 0 and 5,000. Saturated async endpoints return HTTP `503`.

## Configuration

| Property | Default | Description |
|---|---:|---|
| `server.port` | `8080` | HTTP port |
| `server.tomcat.threads.max` | `200` | Maximum servlet worker threads |
| `threadflow.executor.workers` | `16` | Blocking executor and non-blocking completion worker count |
| `threadflow.executor.queue-capacity` | `250` | Blocking queue size; also contributes to non-blocking admission capacity |
| `threadflow.max-delay-ms` | `5000` | Maximum accepted simulated delay |

The non-blocking outstanding-request limit is `workers + queue-capacity`.

## Measurement rules

- End-to-end latency begins after the client receives a concurrency permit and ends after the full response body arrives.
- Percentiles use the nearest-rank method over successful responses only.
- `SUCCESS + HTTP_ERROR + REJECTED + TIMEOUT + TRANSPORT_FAILURE` must equal attempts.
- Valid success responses must contain the matching request ID and `PROCESSED` status.
- Warm-up traffic is excluded from client measurements but remains visible in cumulative server metrics.
- `queue_wait_us` means executor-queue delay for the blocking async endpoint and timer lateness beyond the requested delay for the non-blocking endpoint.

## Documentation

- [Project documentation](docs/PROJECT_DOCUMENTATION.md) — design decisions, code map, request lifecycle, failure behavior, and extension guide.
- [Benchmark results](docs/BENCHMARK_RESULTS.md) — test matrix, measured results, analysis, limitations, and next experiments.
- [Reproducible evidence](docs/benchmark-evidence/20261203-three-trial/) — compact copies of the comparison and verification output used in this README.

## Key learnings

1. Moving blocking work to another executor releases servlet threads but does not make the dependency wait non-blocking.
2. Bounded queues and explicit rejection are essential; otherwise overload can become unbounded memory use and extreme tail latency.
3. Throughput, P95, P99, failures, and queue behavior must be evaluated together—no single metric selects the best design.
4. More workers can raise throughput while worsening scheduling overhead and tail latency.
5. Warm-ups, repeated trials, rotated order, and complete per-request accounting make local measurements more defensible.
6. A timer accurately demonstrates asynchronous waiting mechanics, but production value must be validated with the real dependency, its client, and its connection limits.

## Scope and limitations

This project simulates I/O with `Thread.sleep` or a scheduler. It does not include a real database, external HTTP dependency, distributed tracing, CPU profiling, or production load generator. The benchmark is closed-loop and runs client and server on one Windows host, so operating-system scheduling and other local activity influence results. Do not generalize these numbers to production hardware or workloads.

## Author

- Gideon Samuel (Intern @Growfin.ai)
