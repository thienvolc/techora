param(
    [string] $BackendUrl = "http://localhost:8080",
    [string] $K6BaseUrl = "http://host.docker.internal:8080",
    [int] $Page = 0,
    [int] $PageSize = 20,
    [int] $SmokeVus = 50,
    [string] $SmokeDuration = "1m",
    [int] $MainVus = 50,
    [string] $MainDuration = "5m",
    [int] $ThinkTimeMs = 500,
    [string] $CacheMode = "Redis + Caffeine listing cache",
    [string] $ResultRoot = "benchmarks/results/product-listing-browse",
    [string] $DockerStatsContainers = "techora-benchmark-postgres techora-benchmark-redis"
)

$ErrorActionPreference = "Stop"

$repoRoot = Resolve-Path (Join-Path $PSScriptRoot "../..")
$scriptRoot = Join-Path $repoRoot "benchmarks/k6"
$timestamp = Get-Date -Format "yyyyMMdd-HHmmss"
$resultDir = Join-Path $repoRoot (Join-Path $ResultRoot $timestamp)

. (Join-Path $PSScriptRoot "lib/benchmark-db-stats.ps1")

$cacheName = "product-listing"
$cacheMetrics = @(
    "techora.cache.local.hit",
    "techora.cache.local.miss",
    "techora.cache.redis.hit",
    "techora.cache.redis.miss",
    "techora.cache.redis.bypassed"
)

New-Item -ItemType Directory -Force $resultDir | Out-Null

function Join-Url($baseUrl, $path) {
    return $baseUrl.TrimEnd("/") + "/" + $path.TrimStart("/")
}

function Assert-BackendReady {
    $health = Invoke-RestMethod -Uri (Join-Url $BackendUrl "/actuator/health")
    if ($health.status -ne "UP") {
        throw "Backend health is not UP. Current status: $($health.status)"
    }

    $listing = Invoke-RestMethod -Uri (Join-Url $BackendUrl "/api/v1/products?page=$Page&size=$PageSize")
    if ($listing.data.items.Count -le 0) {
        throw "Benchmark product listing seed is not ready. Expected listing items."
    }
}

function Get-AdminHeaders {
    $login = Invoke-RestMethod `
        -Method Post `
        -Uri (Join-Url $BackendUrl "/api/v1/auth/login") `
        -ContentType "application/json" `
        -Body '{"username":"benchmark-admin","password":"benchmark-admin-password"}'

    return @{ Authorization = "Bearer $($login.data.accessToken)" }
}

function Get-MetricValue($headers, $metricName) {
    $metricUrl = Join-Url $BackendUrl "/actuator/metrics/$metricName"
    $metricUrl = $metricUrl + "?tag=cache:$cacheName"

    try {
        $metric = Invoke-RestMethod -Headers $headers -Uri $metricUrl
        $measurement = $metric.measurements |
            Where-Object { $_.statistic -in @("VALUE", "COUNT") } |
            Select-Object -First 1
        if ($null -eq $measurement) {
            return 0
        }
        return [double] $measurement.value
    } catch {
        if ($_.Exception.Response.StatusCode.value__ -eq 404) {
            return 0
        }
        throw
    }
}

function Capture-Snapshot($name, $headers) {
    $snapshotDir = Join-Path $resultDir $name
    New-Item -ItemType Directory -Force $snapshotDir | Out-Null

    $metricValues = [ordered]@{}
    foreach ($metricName in $cacheMetrics) {
        $metricValues[$metricName] = Get-MetricValue $headers $metricName
    }
    $metricValues | ConvertTo-Json -Depth 4 | Set-Content -Path (Join-Path $snapshotDir "cache-metrics.json")
    Capture-BenchmarkProductReadModelDbStats $snapshotDir

    $javaProcesses = Get-Process -Name java -ErrorAction SilentlyContinue |
        Select-Object Id, ProcessName, CPU, WorkingSet64, PagedMemorySize64, StartTime
    $javaProcesses | ConvertTo-Json -Depth 4 | Set-Content -Path (Join-Path $snapshotDir "java-processes.json")

    $containers = $DockerStatsContainers -split "\s+" | Where-Object { $_ }
    docker stats @containers --no-stream --format "table {{.Name}}\t{{.CPUPerc}}\t{{.MemUsage}}" |
        Set-Content -Path (Join-Path $snapshotDir "docker-stats.txt")

    docker exec techora-benchmark-redis redis-cli INFO stats |
        Set-Content -Path (Join-Path $snapshotDir "redis-stats.txt")

    docker exec techora-benchmark-redis redis-cli INFO memory |
        Set-Content -Path (Join-Path $snapshotDir "redis-memory.txt")
}

function Invoke-K6Run($name, $vus, $duration) {
    $summaryFileName = "$name-summary.json"
    $logFile = Join-Path $resultDir "$name-k6.log"

    $dockerArgs = @(
        "run", "--rm",
        "-e", "BASE_URL=$K6BaseUrl",
        "-e", "VUS=$vus",
        "-e", "DURATION=$duration",
        "-e", "PAGE=$Page",
        "-e", "PAGE_SIZE=$PageSize",
        "-e", "THINK_TIME_MS=$ThinkTimeMs",
        "-e", "SUMMARY_PATH=/results/$summaryFileName",
        "-v", "$($resultDir):/results",
        "-v", "$($scriptRoot):/scripts:ro",
        "grafana/k6", "run", "/scripts/product-listing-browse.js"
    )

    & docker @dockerArgs *> $logFile
    if ($LASTEXITCODE -ne 0) {
        throw "k6 $name run failed with exit code $LASTEXITCODE. See $logFile"
    }

    $summaryPath = Join-Path $resultDir $summaryFileName
    if (!(Test-Path $summaryPath)) {
        throw "k6 $name run did not create $summaryPath"
    }

    $summary = Read-Summary $name
    $durationSummary = $summary.metrics.http_req_duration.values
    $requests = $summary.metrics.http_reqs.values
    $failed = $summary.metrics.http_req_failed.values
    Write-Host "$name k6: requests=$($requests.count), req/s=$([Math]::Round($requests.rate, 2)), failed_rate=$([Math]::Round($failed.rate, 6)), avg_ms=$([Math]::Round($durationSummary.avg, 2)), p95_ms=$([Math]::Round($durationSummary.'p(95)', 2)), p99_ms=$([Math]::Round($durationSummary.'p(99)', 2))"
}

function Read-Summary($name) {
    $summaryPath = Join-Path $resultDir "$name-summary.json"
    return Get-Content -Raw -Path $summaryPath | ConvertFrom-Json
}

function Metric-Delta($before, $after, $metricName) {
    $beforeValue = [double] $before.PSObject.Properties[$metricName].Value
    $afterValue = [double] $after.PSObject.Properties[$metricName].Value
    return $afterValue - $beforeValue
}

function Summary-Row($name, $summary) {
    $duration = $summary.metrics.http_req_duration.values
    $requests = $summary.metrics.http_reqs.values
    $failed = $summary.metrics.http_req_failed.values

    return "| $name | $($requests.count) | $([Math]::Round($requests.rate, 2)) | $([Math]::Round($duration.avg, 2)) | $([Math]::Round($duration.'p(95)', 2)) | $([Math]::Round($duration.'p(99)', 2)) | $([Math]::Round($failed.rate, 6)) |"
}

function Write-Report {
    $smokeSummary = Read-Summary "smoke"
    $mainSummary = Read-Summary "main"
    $beforeMain = Get-Content -Raw -Path (Join-Path $resultDir "before-main/cache-metrics.json") | ConvertFrom-Json
    $afterMain = Get-Content -Raw -Path (Join-Path $resultDir "after-main/cache-metrics.json") | ConvertFrom-Json
    $afterMainDbStats = Read-BenchmarkProductReadModelDbStats $resultDir "after-main"
    $mainRequestCount = [double] $mainSummary.metrics.http_reqs.values.count
    $dbTotals = Get-BenchmarkDbStatsTotals $afterMainDbStats $mainRequestCount

    $report = @(
        "# Product Listing Browse Benchmark Report",
        "",
        "Generated: $(Get-Date -Format "yyyy-MM-dd HH:mm:ss zzz")",
        "",
        "## Environment",
        "",
        '- Workload: `GET /api/v1/products?page=0&size=20`',
        '- Dataset: `10,000` seeded `product_read_models`',
        '- Listing cache policy: first page, default size, no keyword, TTL-only',
        "- Page: ``$Page``",
        "- Page size: ``$PageSize``",
        "- Think time: ``$ThinkTimeMs ms`` per request loop",
        "- k6 base URL: ``$K6BaseUrl``",
        "- Backend: single local JVM instance",
        '- JVM heap: `-Xms768m -Xmx768m`',
        '- Docker/WSL target: `4 CPU`, about `8GB RAM`',
        "- Cache mode: $CacheMode",
        "",
        "## k6 Results",
        "",
        "| Run | Requests | Req/s | Avg ms | p95 ms | p99 ms | Failed rate |",
        "| --- | ---: | ---: | ---: | ---: | ---: | ---: |",
        (Summary-Row "Smoke" $smokeSummary),
        (Summary-Row "Main" $mainSummary),
        "",
        "## Main Run Cache Metric Delta",
        "",
        "| Metric | Delta |",
        "| --- | ---: |"
    )

    foreach ($metricName in $cacheMetrics) {
        $report += "| ``$metricName`` | $(Metric-Delta $beforeMain $afterMain $metricName) |"
    }

    $report += @(
        "",
        "## Main Run Product Read Model DB Query Stats",
        "",
        "| Metric | Value |",
        "| --- | ---: |",
        "| Query calls | $($dbTotals.Calls) |",
        "| Rows returned | $($dbTotals.Rows) |",
        "| Calls/request | $([Math]::Round($dbTotals.CallsPerRequest, 6)) |",
        "| Total exec ms | $([Math]::Round($dbTotals.TotalExecMs, 3)) |",
        "| Mean exec ms/call | $([Math]::Round($dbTotals.MeanExecMs, 3)) |",
        "",
        "### Top Product Read Model Statements",
        "",
        "| Query | Calls | Rows | Total exec ms | Mean exec ms |",
        "| --- | ---: | ---: | ---: | ---: |"
    )

    $report += ConvertTo-BenchmarkDbStatsMarkdownRows $afterMainDbStats

    $report += @(
        "",
        "## Evidence Files",
        "",
        '- `smoke-summary.json`, `main-summary.json`',
        '- `smoke-k6.log`, `main-k6.log`',
        '- `before-main/cache-metrics.json`, `after-main/cache-metrics.json`',
        '- `before-main/db-product-read-model-stats.json`, `after-main/db-product-read-model-stats.json`',
        '- `before-main/docker-stats.txt`, `after-main/docker-stats.txt`',
        '- `before-main/redis-stats.txt`, `after-main/redis-stats.txt`',
        "",
        'DB query stats are captured with `pg_stat_statements` and filtered to statements referencing `product_read_models`.'
    )

    $report -join [Environment]::NewLine | Set-Content -Path (Join-Path $resultDir "report.md")
}

Push-Location $repoRoot
try {
    Write-Host "Writing product listing browse benchmark evidence to $resultDir"
    Assert-BackendReady
    $headers = Get-AdminHeaders
    Initialize-BenchmarkDbStats

    Reset-BenchmarkDbStats
    Capture-Snapshot "before-smoke" $headers
    Invoke-K6Run "smoke" $SmokeVus $SmokeDuration
    Capture-Snapshot "after-smoke" $headers

    Reset-BenchmarkDbStats
    Capture-Snapshot "before-main" $headers
    Invoke-K6Run "main" $MainVus $MainDuration
    Capture-Snapshot "after-main" $headers

    Write-Report
    Write-Host "Benchmark evidence created at $resultDir"
} finally {
    Pop-Location
}
