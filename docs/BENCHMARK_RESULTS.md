# Benchmark Results and Analysis

## Verification status

| Check | Result |
|---|---|
| Verification date | 3 December 2026 |
| Runtime | Java 17.0.11 |
| Build tool | Maven 3.9.14 |
| Operating system | Windows 11 |
| Automated tests | 9 passed, 0 failed, 0 errors, 0 skipped |
| Measured requests in primary comparison | 450,000 total: 50,000 × 3 modes × 3 trials |
| Warm-up requests | 45,000 total: 5,000 × 3 modes × 3 trials |
| Failed measured requests | 0 |
| Maximum client concurrency | 100 |
| Requested simulated wait | 5 ms |
| Blocking/non-blocking application workers | 32 |
| Configured queue capacity | 500 |
| Non-blocking outstanding limit | 532 |

The primary figures below are copied from `reports/latency-20261203-082927`. Compact evidence is committed under `docs/benchmark-evidence/20261203-three-trial`.

## Primary three-trial comparison

| Approach | Trial | Successful RPS | P95 | P99 | Success |
|---|---:|---:|---:|---:|---:|
| Baseline | 1 | 887.49 | 332.144 ms | 856.078 ms | 50,000 |
| Baseline | 2 | 9,785.92 | 15.226 ms | 21.349 ms | 50,000 |
| Baseline | 3 | 9,521.97 | 15.837 ms | 22.966 ms | 50,000 |
| Blocking async server | 1 | 828.50 | 279.678 ms | 616.723 ms | 50,000 |
| Blocking async server | 2 | 5,142.00 | 23.288 ms | 31.436 ms | 50,000 |
| Blocking async server | 3 | 5,161.52 | 22.240 ms | 29.104 ms | 50,000 |
| Non-blocking wait | 1 | 5,803.19 | 23.619 ms | 53.811 ms | 50,000 |
| Non-blocking wait | 2 | 6,212.27 | 19.307 ms | 28.177 ms | 50,000 |
| Non-blocking wait | 3 | 6,098.65 | 19.843 ms | 31.767 ms | 50,000 |
| **Baseline median** | — | **9,521.97** | **15.837 ms** | **22.966 ms** | **50,000/trial** |
| **Blocking async median** | — | **5,142.00** | **23.288 ms** | **31.436 ms** | **50,000/trial** |
| **Non-blocking median** | — | **6,098.65** | **19.843 ms** | **31.767 ms** | **50,000/trial** |

Trial 1 shows substantial host interference for the baseline and blocking async modes. The median limits the effect of that outlier, but it does not remove the need for more independent sessions on an isolated host.

## Interpretation

### Non-blocking versus blocking async server

Using the medians from the primary session:

| Metric | Blocking async | Non-blocking | Change |
|---|---:|---:|---:|
| Successful RPS | 5,142.00 | 6,098.65 | **+18.6%** |
| P95 | 23.288 ms | 19.843 ms | **14.8% lower** |
| P99 | 31.436 ms | 31.767 ms | **1.1% higher** |

The non-blocking design improved throughput and P95 in this session but did not improve P99. Another completed session (`latency-20261203-082411`) showed a 6.3% P99 reduction, from 39.300 ms to 36.823 ms. Two other sessions showed worse optimized P99. Therefore, the correct conclusion is that the implementation demonstrates the intended concurrency behavior and a promising throughput/P95 result, while P99 improvement is not yet stable enough to claim.

### Baseline versus async designs

The synchronous baseline had the best median RPS and tail latency. This result is plausible for the tested conditions:

- The simulated wait is only 5 ms.
- Tomcat permits up to 200 servlet workers.
- The async comparisons use 32 application workers.
- Async completion adds scheduling, future, serialization, and dispatch overhead.

The comparison answers a design question, not “which line of code is universally fastest.” A fair production decision must match concurrency limits and use the real dependency.

## Earlier stage observations

Before the three-trial non-blocking comparison, single local runs measured the following stages. These observations are retained for completeness but carry less evidential weight because they were not repeated in the same controlled session.

| Tested stage | Configuration | Successful RPS | P95 | P99 | Interpretation |
|---|---|---:|---:|---:|---|
| Baseline | Sync client + sync endpoint | 4,249.94 | 34.945 ms | 83.288 ms | Historical reference only |
| Async client | Async client + sync endpoint | 505.74 | 496.367 ms | 1,820.418 ms | Severe local interference; do not attribute to async client alone |
| Async server | 16 workers / queue 250 | 2,499.47 | **43.390 ms** | **68.222 ms** | Best tail latency of these three worker-count observations |
| Tuned server | 8 workers / queue 100 | 1,293.29 | 79.454 ms | 93.194 ms | Under-provisioned for this offered concurrency |
| Tuned server | 32 workers / queue 500 | **3,702.42** | 46.938 ms | 96.408 ms | Highest async-server throughput, worse tail than 16 workers |

All listed historical full runs completed all 50,000 requests without HTTP errors, rejection, timeouts, or transport failures. They reinforce an important lesson: increasing worker count can increase throughput without improving tail latency.

## Tested and proposed approach matrix

| Status | Approach | What it tests | Current latency evidence | Next decision |
|---|---|---|---|---|
| Tested | Sync baseline | Cost of direct blocking servlet processing | Median P95 15.837 ms; P99 22.966 ms | Keep as a reference, not a production recommendation |
| Tested | Async client | Client scheduling change only | Historical P95 496.367 ms; P99 1,820.418 ms | Repeat on isolated host before interpreting |
| Tested | Blocking async server | Servlet release with bounded worker pool | Median P95 23.288 ms; P99 31.436 ms at 32 workers | Useful isolation, but workers still block |
| Tested | Worker tuning | 8, 16, and 32 application workers | Historical P99 93.194, 68.222, and 96.408 ms | Tune against workload and SLO, not maximum throughput alone |
| Tested | Non-blocking wait | Release workers during simulated I/O | Median P95 19.843 ms; P99 31.767 ms | Promising throughput/P95; repeat P99 testing |
| Proposed | Real async HTTP/database client | Real dependency behavior and connection limits | Not measured | Replace timer and run isolated load tests |
| Proposed | Deadline/cancellation propagation | Prevent abandoned downstream work | Not measured | Add before production adoption |
| Proposed | Production telemetry | CPU, heap, GC, context switches, traces, histograms | Not measured | Required to support resource-efficiency claims |
| Proposed | Distributed/open-loop load test | Independent load generation and fixed offered rate | Not measured | Required for capacity and overload conclusions |

## Acceptance and correctness checks

A benchmark session is considered valid only when:

- Every request ID is recorded exactly once.
- All terminal outcome counters sum to attempted requests.
- Every successful body has the expected request ID and `PROCESSED` status.
- Maximum observed client concurrency does not exceed the configured value.
- Warm-up completes successfully before timed measurement.
- No measured request has an HTTP error, rejection, timeout, or transport failure for the normal-load comparison.
- The result and configuration files are preserved.

The `Verify-Latency.ps1` script also evaluates an explicit P99 target, defaulting to 83.29 ms. Target compliance and same-session improvement are separate fields to avoid conflating an absolute SLO-like threshold with a relative comparison.

## Limitations

1. The timer and sleep model are simulations, not a real dependency.
2. Client and server run on the same Windows machine.
3. The benchmark is closed-loop; slower responses reduce offered load.
4. The 5 ms wait is especially sensitive to scheduler resolution and local activity.
5. The baseline can use a larger servlet pool than the 32-worker async configurations.
6. CPU, memory, allocation, garbage collection, and context switches were not recorded.
7. The primary run contains a visibly disturbed first trial.
8. A three-trial median is useful but insufficient for a production capacity decision.

## Recommended next experiment

Use an isolated host and a second load-generator machine. Replace the timer with the target async dependency, hold all connection and concurrency limits constant, and run at least five rotated trials at several wait distributions and offered loads. Record P50/P95/P99, throughput, errors, rejections, CPU, memory, GC, pool saturation, and downstream latency. Define the acceptance threshold before running the experiment.

## Key learnings

- Asynchronous APIs and non-blocking dependency calls are separate design choices.
- Bounded admission makes saturation explicit and testable.
- Local averages can hide unstable tail behavior; P95 and P99 need repeated trials.
- Executor sizing is a tradeoff, not a monotonic optimization.
- Correct request accounting is as important as the headline latency number.
- Measured evidence should be separated from proposed improvements and production assumptions.

## Author

- Gideon Samuel (Intern @Growfin.ai)
