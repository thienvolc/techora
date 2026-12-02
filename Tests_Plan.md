# Techora Testing Roadmap

Updated: 2026-07-20

Goal: turn Techora from "feature-complete" into a project with verifiable backend reliability evidence for README/CV. Priority is not raw coverage first, but tests that prove hard production behaviors: payment correctness, idempotency, inventory consistency, outbox reliability, cache correctness, and benchmarkable performance.

## Current Status

Overall roadmap progress: about 45-50%.

- [x] Testcontainers-based integration test foundation
- [x] VNPAY IPN input-map tests for core callback cases
- [x] Idempotency tests
- [x] Inventory concurrency tests
- [x] Outbox integration tests
- [x] Cache correctness tests
- [ ] k6 benchmarks
- [ ] Docker/CI/reporting

## Local Test Environment

Use this on Windows when running Testcontainers locally:

```powershell
$env:JAVA_HOME="C:\Program Files\Java\jdk-21"
$env:Path="$env:JAVA_HOME\bin;$env:Path"
$env:DOCKER_HOST="tcp://localhost:2375"
Remove-Item Env:TESTCONTAINERS_HOST_OVERRIDE -ErrorAction SilentlyContinue
$env:TESTCONTAINERS_RYUK_DISABLED="true"
```

Run current payment IPN integration tests:

```powershell
cd backend
.\mvnw.cmd '-Dit.test=HandleVnPayIpnUseCaseIT' verify
```

## Week 1: Payment/IPN, Idempotency, Inventory Concurrency

Objective: lock down the highest-risk business correctness paths before doing broader infrastructure tests.

### Test Infrastructure

- [x] Add Testcontainers dependencies for PostgreSQL, Redis, Kafka
- [x] Add Maven Failsafe for `*IT.java`
- [x] Add `integration-test` profile configuration
- [x] Add `AbstractIntegrationTest`
- [x] Add common `TestFixtures`
- [x] Add smoke integration test that boots with external containers

### Payment / VNPAY IPN

- [x] Test invalid signature does not mutate payment, attempt, or order
- [x] Test successful IPN confirms attempt, payment, and order
- [x] Test duplicate success IPN is idempotent and does not append duplicate outbox row
- [x] Test amount mismatch moves payment and attempt to reconciliation
- [x] Test late success IPN moves payment and attempt to reconciliation
- [x] Test unknown `txnRef` returns provider-compatible not found response
- [x] Test provider failed result marks attempt failed and keeps payment/order pending
- [x] Test duplicate failed callback is idempotent
- [x] Test attempt already handled after reconciliation is not mutated by provider retry
- [x] Test raw provider evidence is stored for failure and reconciliation paths

### Idempotency

- [x] Test first checkout command stores idempotency result
- [x] Test repeated checkout with same key and same payload replays stored response
- [x] Test same idempotency key with different payload returns conflict
- [x] Test concurrent same-key checkout creates only one order/payment flow
- [x] Test initiate payment repeated for same order returns existing pending attempt/payment URL
- [x] Test expired payment attempt is not reused when initiating payment again
- [x] Test idempotency expiration policy does not replay expired key

### Inventory Concurrency

- [x] Test concurrent reservation for same product cannot oversell
- [x] Test deterministic product lock ordering for multi-item reservation
- [x] Test duplicate reservation per order is guarded
- [x] Test payment success confirms reserved inventory
- [x] Test order timeout/cancel releases reserved inventory
- [x] Test inventory invariant reconciliation detects mismatch

## Week 2: Outbox Integration Tests and Cache Correctness Tests

Objective: prove infrastructure reliability behavior with real PostgreSQL, Kafka, Redis, and Caffeine wiring.

### Outbox Integration

- [x] Test payment confirmed event records outbox row with topic, key, event version, envelope, and scalar payload
- [x] Test payment failed event records outbox row
- [x] Test reconciliation required event records outbox row
- [x] Test relay claims pending rows with `SKIP LOCKED`
- [x] Test successful Kafka publish marks rows `PUBLISHED`
- [x] Test Kafka publish failure schedules retry with backoff
- [x] Test retry exhaustion marks row `FAILED`
- [x] Test stale processing rows are released back to `PENDING`
- [x] Test lost ownership during mark published/failure is observable
- [x] Test batch relay does not execute payment/order business handler

### Cache Correctness

- [x] Test product detail cache hit avoids database read
- [x] Test product detail precise eviction after product update
- [x] Test listing cache is TTL-only and not evicted by product/stock changes
- [x] Test Redis down path falls back to database/Caffeine instead of failing API
- [x] Test Redis temporary bypass after repeated Redis failures
- [x] Test Caffeine local cache TTL is shorter than Redis TTL
- [x] Test single-flight/request coalescing prevents duplicate DB loads for same hot key
- [ ] Test negative caching policy if product detail 404 is implemented

## Week 3: k6 Benchmarks

Objective: generate honest numbers for README/CV. Only record numbers actually measured.

### Product Cache Benchmark

- [x] Add k6 script for product detail hot-read
- [x] Add k6 script for product listing browse endpoint
- [x] Measure no-cache baseline
- [ ] Measure Redis-only behavior if configurable
- [x] Measure Redis + Caffeine behavior
- [x] Record throughput, average latency, p95, p99, error rate
- [x] Record DB query reduction or repository call reduction if observable
- [x] Record cache hit/miss ratio from metrics

### Inventory Reservation Benchmark

- [ ] Add k6 script for concurrent reservation/checkout pressure
- [ ] Test same-product contention
- [ ] Test mixed-product contention
- [ ] Record successful reservations
- [ ] Record rejected reservations
- [ ] Record oversell count, expected value must be zero
- [ ] Record p95/p99 latency under lock contention

### Outbox Relay Benchmark

- [ ] Add seed script for pending outbox rows
- [ ] Benchmark relay throughput with one application instance
- [ ] Benchmark relay throughput with multiple relay workers if supported
- [ ] Record publish success rate
- [ ] Record retry behavior under simulated Kafka failure
- [ ] Record end-to-end event latency from row created to published

## Week 4: Docker, GitHub Actions, README Benchmark Report

Objective: make the project reproducible and reviewable by another engineer.

### Docker / Compose

- [ ] Add or verify multi-stage Dockerfile for backend
- [ ] Update docker-compose for PostgreSQL, Redis, Kafka, Kafka UI, backend
- [ ] Add healthchecks where useful
- [ ] Add environment variables aligned with local/integration profiles
- [ ] Verify app boots from compose
- [ ] Verify integration dependencies can be run locally

### GitHub Actions

- [ ] Add CI workflow for compile
- [ ] Add unit test job
- [ ] Add integration test job or documented manual trigger if too heavy
- [ ] Add static check job if project has chosen tool
- [ ] Add Docker build job
- [ ] Cache Maven dependencies
- [ ] Publish test reports as workflow artifacts if practical

### README / Evidence

- [ ] Add "Testing Strategy" section
- [ ] Add "Integration Test Infrastructure" section
- [ ] Add "Benchmark Methodology" section
- [ ] Add benchmark table for product cache
- [ ] Add benchmark table for inventory reservation
- [ ] Add benchmark table for outbox relay
- [ ] Document exact machine/environment used for benchmark
- [ ] Only include numbers that were actually measured

## CV Evidence Targets

Use these only after the corresponding work is complete.

- [x] "Built JUnit 5 and Testcontainers integration tests for payment IPN, idempotency, inventory reservation, Redis cache, and Kafka outbox flows using real PostgreSQL, Redis, and Kafka containers."
- [ ] "Benchmarked product cache, inventory reservation, and outbox relay with k6, measuring throughput, p95/p99 latency, cache hit rate, and database query reduction."
- [x] "Validated duplicate payment callbacks, late IPN, amount mismatch, and idempotent command replay through integration tests."
- [x] "Verified oversell prevention under concurrent checkout using row-level locking and deterministic product lock ordering."
