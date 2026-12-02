param(
    [string] $BackendUrl = "http://localhost:8080",
    [string] $K6BaseUrl = "http://host.docker.internal:8080",
    [int] $OversellVus = 100,
    [int] $InitialStock = 20,
    [int] $IdemVus = 50,
    [string] $ResultRoot = "benchmarks/results/checkout-concurrency-idempotency"
)

$ErrorActionPreference = "Stop"

$repoRoot = Resolve-Path (Join-Path $PSScriptRoot "../..")
$scriptRoot = Join-Path $repoRoot "benchmarks/k6"
$timestamp = Get-Date -Format "yyyyMMdd-HHmmss"
$runId = "chk-$timestamp"
$resultDir = Join-Path $repoRoot (Join-Path $ResultRoot $timestamp)
New-Item -ItemType Directory -Force $resultDir | Out-Null

function Join-Url($baseUrl, $path) {
    return $baseUrl.TrimEnd("/") + "/" + $path.TrimStart("/")
}

function Invoke-PsqlScalar($sql) {
    $val = docker exec techora-benchmark-postgres psql -U techora -d techora_benchmark -t -A -c $sql
    if ($LASTEXITCODE -ne 0) { throw "psql failed for: $sql" }
    return ($val -join "").Trim()
}

Write-Host "=== [1/4] Authenticating benchmark-admin & finding category ==="
$adminLogin = Invoke-RestMethod -Method Post -Uri (Join-Url $BackendUrl "/api/v1/auth/login") `
    -ContentType "application/json" `
    -Body '{"username":"benchmark-admin","password":"benchmark-admin-password"}'
$adminHeaders = @{ Authorization = "Bearer $($adminLogin.data.accessToken)" }

$categoryId = Invoke-PsqlScalar "SELECT id FROM categories LIMIT 1;"
if (-not $categoryId) {
    $catResp = Invoke-RestMethod -Method Post -Uri (Join-Url $BackendUrl "/api/v1/admin/categories") `
        -Headers $adminHeaders -ContentType "application/json" `
        -Body (@{ name = "Benchmark Category $runId"; description = "Auto-created for benchmark"; active = $true } | ConvertTo-Json)
    $categoryId = $catResp.data.id
}
Write-Host "Using categoryId=$categoryId"

Write-Host "=== [2/4] Creating dedicated test products ==="
$oversellBody = @{
    name = "Oversell Test Product $runId"
    sku = "OVERSELL-$runId"
    description = "Limited stock product for k6 concurrency benchmark"
    price = 100000
    initialStockQuantity = $InitialStock
    categoryId = $categoryId
    status = "ACTIVE"
} | ConvertTo-Json

$oversellResp = Invoke-RestMethod -Method Post -Uri (Join-Url $BackendUrl "/api/v1/admin/products") `
    -Headers $adminHeaders -ContentType "application/json" -Body $oversellBody
$oversellProductId = $oversellResp.data.id

$idemBody = @{
    name = "Idempotency Test Product $runId"
    sku = "IDEM-$runId"
    description = "Product for k6 idempotency retry storm benchmark"
    price = 100000
    initialStockQuantity = 100
    categoryId = $categoryId
    status = "ACTIVE"
} | ConvertTo-Json

$idemResp = Invoke-RestMethod -Method Post -Uri (Join-Url $BackendUrl "/api/v1/admin/products") `
    -Headers $adminHeaders -ContentType "application/json" -Body $idemBody
$idemProductId = $idemResp.data.id

Write-Host "Created oversellProductId=$oversellProductId (stock=$InitialStock)"
Write-Host "Created idemProductId=$idemProductId (stock=100)"

Write-Host "=== [3/4] Registering $OversellVus oversell users + 1 idempotency user & pre-filling carts ==="
$oversellUsers = @()
for ($i = 1; $i -le $OversellVus; $i++) {
    $uname = "ov_${timestamp}_$i"
    $regBody = @{ username = $uname; password = "Password123!" } | ConvertTo-Json
    $reg = Invoke-RestMethod -Method Post -Uri (Join-Url $BackendUrl "/api/v1/auth/register") `
        -ContentType "application/json" -Body $regBody
    $tok = $reg.data.accessToken
    $hdr = @{ Authorization = "Bearer $tok" }
    $cartBody = @{ productId = $oversellProductId; quantity = 1 } | ConvertTo-Json
    Invoke-RestMethod -Method Post -Uri (Join-Url $BackendUrl "/api/v1/cart/items") `
        -Headers $hdr -ContentType "application/json" -Body $cartBody | Out-Null
    $oversellUsers += @{ username = $uname; token = $tok }
}

$idemUname = "id_${timestamp}_1"
$idemReg = Invoke-RestMethod -Method Post -Uri (Join-Url $BackendUrl "/api/v1/auth/register") `
    -ContentType "application/json" -Body (@{ username = $idemUname; password = "Password123!" } | ConvertTo-Json)
$idemTok = $idemReg.data.accessToken
Invoke-RestMethod -Method Post -Uri (Join-Url $BackendUrl "/api/v1/cart/items") `
    -Headers @{ Authorization = "Bearer $idemTok" } -ContentType "application/json" `
    -Body (@{ productId = $idemProductId; quantity = 1 } | ConvertTo-Json) | Out-Null

$seedPayload = @{
    oversellProductId = $oversellProductId
    idemProductId = $idemProductId
    oversellUsers = $oversellUsers
    idempotencyUser = @{ username = $idemUname; token = $idemTok }
}
$seedPath = Join-Path $resultDir "seed-data.json"
$seedPayload | ConvertTo-Json -Depth 5 | Set-Content -Path $seedPath -Encoding UTF8

Write-Host "=== [4/4] Running k6 concurrency & idempotency storms ==="
$k6Log = Join-Path $resultDir "k6.log"
$dockerArgs = @(
    "run", "--rm",
    "--cpus=2", "--memory=1g",
    "-e", "BASE_URL=$K6BaseUrl",
    "-e", "RUN_ID=$runId",
    "-e", "IDEM_VUS=$IdemVus",
    "-e", "DATA_PATH=/results/seed-data.json",
    "-e", "SUMMARY_PATH=/results/summary.json",
    "-v", "$($resultDir):/results",
    "-v", "$($scriptRoot):/scripts:ro",
    "grafana/k6", "run", "/scripts/checkout-concurrency-idempotency.js"
)
& docker @dockerArgs *> $k6Log
if ($LASTEXITCODE -ne 0) {
    Get-Content $k6Log | Select-Object -Last 30
    throw "k6 checkout concurrency run failed with exit code $LASTEXITCODE"
}

Write-Host "=== Verifying invariants in PostgreSQL ==="
$ovOrders = [int](Invoke-PsqlScalar "SELECT COUNT(DISTINCT order_id) FROM order_items WHERE product_id = '$oversellProductId';")
$ovItemsQty = [int](Invoke-PsqlScalar "SELECT COALESCE(SUM(quantity), 0) FROM order_items WHERE product_id = '$oversellProductId';")
$ovInv = Invoke-PsqlScalar "SELECT quantity_on_hand || ',' || reserved_quantity FROM inventory_items WHERE product_id = '$oversellProductId';"
$ovResCount = [int](Invoke-PsqlScalar "SELECT COUNT(*) FROM inventory_reservations WHERE product_id = '$oversellProductId';")

$idOrders = [int](Invoke-PsqlScalar "SELECT COUNT(DISTINCT order_id) FROM order_items WHERE product_id = '$idemProductId';")
$idInv = Invoke-PsqlScalar "SELECT quantity_on_hand || ',' || reserved_quantity FROM inventory_items WHERE product_id = '$idemProductId';"
$idKeyCount = [int](Invoke-PsqlScalar "SELECT COUNT(*) FROM idempotency_keys WHERE idempotency_key = 'idem-storm-$runId';")

$summary = Get-Content -Raw (Join-Path $resultDir "summary.json") | ConvertFrom-Json
$dur = $summary.metrics.http_req_duration.values
$ov2xx = if ($summary.metrics.oversell_checkout_2xx) { $summary.metrics.oversell_checkout_2xx.values.count } else { 0 }
$ovNon2xx = if ($summary.metrics.oversell_checkout_non_2xx) { $summary.metrics.oversell_checkout_non_2xx.values.count } else { 0 }
$id2xx = if ($summary.metrics.idempotency_checkout_2xx) { $summary.metrics.idempotency_checkout_2xx.values.count } else { 0 }
$idNon2xx = if ($summary.metrics.idempotency_checkout_non_2xx) { $summary.metrics.idempotency_checkout_non_2xx.values.count } else { 0 }

$ovParts = $ovInv -split ","
$idParts = $idInv -split ","

$resultObj = [ordered]@{
    runId = $runId
    oversellScenario = [ordered]@{
        concurrentVus = $OversellVus
        initialStock = $InitialStock
        http2xx = $ov2xx
        httpNon2xx = $ovNon2xx
        dbOrdersCreated = $ovOrders
        dbUnitsOrdered = $ovItemsQty
        dbQuantityOnHand = [int]$ovParts[0]
        dbReservedQuantity = [int]$ovParts[1]
        dbActiveReservations = $ovResCount
        oversells = [Math]::Max(0, $ovItemsQty - $InitialStock)
    }
    idempotencyScenario = [ordered]@{
        concurrentVus = $IdemVus
        http2xx = $id2xx
        httpNon2xx = $idNon2xx
        dbOrdersCreated = $idOrders
        dbReservedQuantity = [int]$idParts[1]
        dbIdempotencyRecords = $idKeyCount
        duplicateOrders = [Math]::Max(0, $idOrders - 1)
    }
    latencyMs = [ordered]@{
        avg = [Math]::Round($dur.avg, 2)
        med = [Math]::Round($dur.med, 2)
        p95 = [Math]::Round($dur.'p(95)', 2)
        p99 = [Math]::Round($dur.'p(99)', 2)
        max = [Math]::Round($dur.max, 2)
    }
}

$resultJsonPath = Join-Path $resultDir "verification-result.json"
$resultObj | ConvertTo-Json -Depth 5 | Set-Content -Path $resultJsonPath -Encoding UTF8
Write-Host ($resultObj | ConvertTo-Json -Depth 5)
Write-Host "Evidence written to: $resultDir"
