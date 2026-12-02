# Product Listing Browse Benchmark

This workload measures the cacheable browse listing:

`GET /api/v1/products?page=0&size=20`

The current product listing cache policy is intentionally narrow: first page, default size, no keyword, sorted by the controller default. Listing cache is TTL-only; it is acceptable for browse data to be briefly stale.

The runner captures cache metrics and `pg_stat_statements` DB query stats for statements referencing `product_read_models`.

## Start Dependencies

```powershell
docker compose -f infrastructure/docker-compose.benchmark.yaml up -d
docker compose -f infrastructure/docker-compose.benchmark.yaml ps
```

If the benchmark database container already exists from an older compose config, recreate it once so `shared_preload_libraries=pg_stat_statements` is active:

```powershell
docker compose -f infrastructure/docker-compose.benchmark.yaml up -d --force-recreate postgres
```

## Start Backend

Cached mode:

```powershell
cd backend
$env:JAVA_HOME="C:\Program Files\Java\jdk-21"
$env:Path="$env:JAVA_HOME\bin;$env:Path"
$env:JAVA_TOOL_OPTIONS="-Xms768m -Xmx768m"
$env:SPRING_PROFILES_ACTIVE="benchmark"
.\mvnw.cmd spring-boot:run
```

No-cache baseline:

```powershell
cd backend
$env:JAVA_HOME="C:\Program Files\Java\jdk-21"
$env:Path="$env:JAVA_HOME\bin;$env:Path"
$env:JAVA_TOOL_OPTIONS="-Xms768m -Xmx768m"
$env:SPRING_PROFILES_ACTIVE="benchmark,benchmark-nocache"
.\mvnw.cmd spring-boot:run
```

Wait until the log shows that 10,000 benchmark product read models were seeded.

## Run

Cached mode:

```powershell
.\benchmarks\scripts\run-product-listing-browse.ps1
```

No-cache baseline:

```powershell
.\benchmarks\scripts\run-product-listing-browse.ps1 -CacheMode "No application cache"
```

If Docker Desktop produces intermittent `dial: i/o timeout` through `host.docker.internal`, run k6 against the current reachable host IPv4 instead:

```powershell
Get-NetIPAddress -AddressFamily IPv4
.\benchmarks\scripts\run-product-listing-browse.ps1 -K6BaseUrl http://<host-ip>:8080
```

The runner executes smoke `50 VUs / 1m`, then main `50 VUs / 5m`, with `500 ms` request-loop think time by default. This default is intended for sustainable latency comparison.

For stress signal only, increase main VUs explicitly:

```powershell
.\benchmarks\scripts\run-product-listing-browse.ps1 -MainVus 300
```

Acceptance: zero 429, zero failed requests, `smoke-summary.json`, `main-summary.json`, and `report.md` are created.

For quick verification only:

```powershell
.\benchmarks\scripts\run-product-listing-browse.ps1 -SmokeVus 2 -SmokeDuration 2s -MainVus 2 -MainDuration 2s
```
