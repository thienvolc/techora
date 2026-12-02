# Product Listing Browse Cache Benchmark Comparison

Generated: 2026-07-23

## Intent

Measure whether the Redis + Caffeine listing cache reduces real database load for the hot browse listing endpoint, not just response latency.

## Workload

- Endpoint: `GET /api/v1/products?page=0&size=20`
- Dataset: `10,000` seeded `product_read_models`
- Load: `50 VUs / 5m`
- Think time: `500 ms`
- Backend: single local JVM instance
- JVM heap: `-Xms768m -Xmx768m`
- Docker/WSL target: `4 CPU`, about `8GB RAM`
- DB query stats: `pg_stat_statements`, filtered to statements referencing `product_read_models`

## Result

| Mode | Evidence | Requests | Req/s | Avg ms | p95 ms | p99 ms | Failed rate | DB calls | DB calls/request |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Redis + Caffeine | `20260723-003925` | 29,692 | 88.93 | 5.06 | 10.27 | 16.31 | 0 | 86 | 0.002896 |
| No application cache | `20260723-004718` | 29,263 | 87.66 | 13.42 | 16.01 | 20.25 | 0 | 58,526 | 2 |

## Observed Difference

- Average latency improved by about `62.3%`.
- p95 latency improved by about `35.9%`.
- p99 latency improved by about `19.5%`.
- Product read-model DB calls/request dropped from `2` to `0.002896`, about `99.85%` fewer DB statement calls.
- Cached main run recorded `29,548` local cache hits, `101` Redis hits, `43` Redis misses, and `0` Redis bypasses.
- The `43` Redis misses explain the remaining `86` DB statement calls, because each uncached listing load issues one page query and one count query.

## Interpretation

This is a sustainable latency comparison, not a max-throughput test. Throughput stays close because the workload is client-paced by think time. The useful evidence is that the cache absorbs almost all hot listing reads while keeping error rate at zero and avoiding Redis bypass.

Do not generalize these numbers to wide browse traffic, keyword search, multi-instance cache invalidation, or peak throughput. Those need separate workloads.
