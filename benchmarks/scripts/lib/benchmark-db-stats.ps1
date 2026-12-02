param(
    [string] $BenchmarkPostgresContainer = "techora-benchmark-postgres",
    [string] $BenchmarkPostgresUser = "techora",
    [string] $BenchmarkPostgresDatabase = "techora_benchmark"
)

function Invoke-BenchmarkPostgresSql($sql) {
    $dockerArgs = @(
        "exec", "-i", $BenchmarkPostgresContainer,
        "psql",
        "-U", $BenchmarkPostgresUser,
        "-d", $BenchmarkPostgresDatabase,
        "-v", "ON_ERROR_STOP=1",
        "-t", "-A",
        "-c", $sql
    )

    $output = & docker @dockerArgs 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "PostgreSQL benchmark query failed: $($output -join [Environment]::NewLine)"
    }

    return ($output -join [Environment]::NewLine).Trim()
}

function Initialize-BenchmarkDbStats {
    Invoke-BenchmarkPostgresSql "CREATE EXTENSION IF NOT EXISTS pg_stat_statements;" | Out-Null
    $loaded = Invoke-BenchmarkPostgresSql "SELECT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'pg_stat_statements');"
    if ($loaded -ne "t") {
        throw "pg_stat_statements extension is not available in $BenchmarkPostgresDatabase."
    }
}

function Reset-BenchmarkDbStats {
    Invoke-BenchmarkPostgresSql "SELECT pg_stat_statements_reset();" | Out-Null
}

function Capture-BenchmarkProductReadModelDbStats($snapshotDir) {
    $sql = @"
WITH product_read_model_statements AS (
    SELECT
        queryid::text AS query_id,
        calls::bigint AS calls,
        rows::bigint AS rows,
        round(total_exec_time::numeric, 3) AS total_exec_time_ms,
        round(mean_exec_time::numeric, 3) AS mean_exec_time_ms,
        left(regexp_replace(query, '\s+', ' ', 'g'), 500) AS query
    FROM pg_stat_statements
    WHERE dbid = (SELECT oid FROM pg_database WHERE datname = current_database())
      AND query ILIKE '%product_read_models%'
      AND query NOT ILIKE '%pg_stat_statements%'
    ORDER BY calls DESC
)
SELECT COALESCE(jsonb_agg(to_jsonb(product_read_model_statements)), '[]'::jsonb)::text
FROM product_read_model_statements;
"@

    $json = Invoke-BenchmarkPostgresSql $sql
    if ([string]::IsNullOrWhiteSpace($json)) {
        $json = "[]"
    }

    Set-Content -Path (Join-Path $snapshotDir "db-product-read-model-stats.json") -Value $json
}

function Read-BenchmarkProductReadModelDbStats($resultDir, $snapshotName) {
    $statsPath = Join-Path $resultDir (Join-Path $snapshotName "db-product-read-model-stats.json")
    if (!(Test-Path $statsPath)) {
        return @()
    }

    $json = Get-Content -Raw -Path $statsPath
    if ([string]::IsNullOrWhiteSpace($json)) {
        return @()
    }

    return @(ConvertFrom-Json $json)
}

function Get-BenchmarkDbStatsTotals($stats, $requestCount) {
    $items = @($stats)
    $calls = ($items | Measure-Object -Property calls -Sum).Sum
    $rows = ($items | Measure-Object -Property rows -Sum).Sum
    $totalExecMs = ($items | Measure-Object -Property total_exec_time_ms -Sum).Sum

    if ($null -eq $calls) {
        $calls = 0
    }
    if ($null -eq $rows) {
        $rows = 0
    }
    if ($null -eq $totalExecMs) {
        $totalExecMs = 0
    }

    $meanExecMs = 0
    if ($calls -gt 0) {
        $meanExecMs = $totalExecMs / $calls
    }

    $callsPerRequest = 0
    if ($requestCount -gt 0) {
        $callsPerRequest = $calls / $requestCount
    }

    return [PSCustomObject]@{
        Calls = [double] $calls
        Rows = [double] $rows
        TotalExecMs = [double] $totalExecMs
        MeanExecMs = [double] $meanExecMs
        CallsPerRequest = [double] $callsPerRequest
    }
}

function ConvertTo-BenchmarkDbStatsMarkdownRows($stats) {
    $items = @($stats) | Select-Object -First 5
    if ($items.Count -eq 0) {
        return @("| none | 0 | 0 | 0 | 0 |")
    }

    return $items | ForEach-Object {
        $query = Escape-BenchmarkMarkdownCell $_.query
        "| ``$query`` | $($_.calls) | $($_.rows) | $($_.total_exec_time_ms) | $($_.mean_exec_time_ms) |"
    }
}

function Escape-BenchmarkMarkdownCell($value) {
    if ($null -eq $value) {
        return ""
    }

    return ([string] $value).Replace("|", "\|").Replace("`r", " ").Replace("`n", " ")
}
