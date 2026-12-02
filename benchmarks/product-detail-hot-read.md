# Product Detail Hot-Read Benchmark

This workload measures `GET /api/v1/products/{slug}` with the product read model backed by Redis + Caffeine two-level cache.

## Environment

- WSL/Docker: 4 CPU, about 8GB RAM.
- Backend: local JVM, single instance.
- Dependencies: PostgreSQL + Redis from `infrastructure/docker-compose.benchmark.yaml`.
- Load generator: Dockerized `grafana/k6`.
- PostgreSQL benchmark port: `15432`.
- PostgreSQL query stats: `pg_stat_statements`.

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

```powershell
cd backend
$env:JAVA_HOME="C:\Program Files\Java\jdk-21"
$env:Path="$env:JAVA_HOME\bin;$env:Path"
$env:JAVA_TOOL_OPTIONS="-Xms768m -Xmx768m"
$env:SPRING_PROFILES_ACTIVE="benchmark"
.\mvnw.cmd spring-boot:run
```

Wait until the log shows that 10,000 benchmark product read models were seeded.

For no-cache baseline, keep the same benchmark profile and add `benchmark-nocache`:

```powershell
cd backend
$env:JAVA_HOME="C:\Program Files\Java\jdk-21"
$env:Path="$env:JAVA_HOME\bin;$env:Path"
$env:JAVA_TOOL_OPTIONS="-Xms768m -Xmx768m"
$env:SPRING_PROFILES_ACTIVE="benchmark,benchmark-nocache"
.\mvnw.cmd spring-boot:run
```

## Smoke Run

Run the evidence runner from the repository root in another terminal while the backend is running.

```powershell
.\benchmarks\scripts\run-product-detail-hot-read.ps1
```

The runner executes smoke `50 VUs / 1m`, then main `300 VUs / 5m`, with `500 ms` request-loop think time by default, and writes evidence to `benchmarks/results/product-detail-hot-read/<timestamp>/`.

Acceptance: zero 429, zero failed requests, `smoke-summary.json`, `main-summary.json`, and `report.md` are created.

For no-cache baseline, use the same runner and label the report:

```powershell
.\benchmarks\scripts\run-product-detail-hot-read.ps1 -CacheMode "No application cache"
```

If Docker Desktop produces intermittent `dial: i/o timeout` through `host.docker.internal`, run k6 against the current reachable host IPv4 instead:

```powershell
Get-NetIPAddress -AddressFamily IPv4
.\benchmarks\scripts\run-product-detail-hot-read.ps1 -K6BaseUrl http://<host-ip>:8080
```

For quick verification only, reduce the load explicitly:

```powershell
.\benchmarks\scripts\run-product-detail-hot-read.ps1 -SmokeVus 2 -SmokeDuration 2s -MainVus 2 -MainDuration 2s -HotSetSize 5
```

## Metrics To Capture

```powershell
docker stats techora-benchmark-postgres techora-benchmark-redis --no-stream
docker exec techora-benchmark-redis redis-cli INFO stats
docker exec techora-benchmark-redis redis-cli INFO memory
```

The runner also captures product read model query stats through `pg_stat_statements`:

- `before-main/db-product-read-model-stats.json`
- `after-main/db-product-read-model-stats.json`

Actuator metrics require an admin token. The benchmark profile seeds:

- username: `benchmark-admin`
- password: `benchmark-admin-password`

```powershell
$login = Invoke-RestMethod `
  -Method Post `
  -Uri http://localhost:8080/api/v1/auth/login `
  -ContentType "application/json" `
  -Body '{"username":"benchmark-admin","password":"benchmark-admin-password"}'

$token = $login.data.accessToken
$headers = @{ Authorization = "Bearer $token" }

Invoke-RestMethod -Headers $headers http://localhost:8080/actuator/metrics/techora.cache.local.hit
Invoke-RestMethod -Headers $headers http://localhost:8080/actuator/metrics/techora.cache.local.miss
Invoke-RestMethod -Headers $headers http://localhost:8080/actuator/metrics/techora.cache.redis.hit
Invoke-RestMethod -Headers $headers http://localhost:8080/actuator/metrics/techora.cache.redis.miss
Invoke-RestMethod -Headers $headers http://localhost:8080/actuator/metrics/techora.cache.redis.bypassed
```

Some metric names are created lazily and may return `404` until the related cache path has been hit.
