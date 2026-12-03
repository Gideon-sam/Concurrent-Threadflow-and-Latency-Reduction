param(
    [ValidateRange(1,1000000)][int]$Requests = 50000,
    [ValidateRange(1,1000)][int]$Concurrency = 100,
    [ValidateRange(1,20)][int]$Trials = 3,
    [ValidateRange(0,1000000)][int]$WarmupRequests = 5000,
    [ValidateRange(1024,65535)][int]$Port = 18082,
    [ValidateRange(0.001,300000)][double]$P99TargetMs = 83.29
)
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
& mvn -q '-Dthreadflow.build.directory=build/latency-verification' package
if ($LASTEXITCODE -ne 0) { throw 'Build/tests failed' }
if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) { throw "Port $Port is occupied" }
$runDirectory = 'reports/latency-' + (Get-Date -Format 'yyyyMMdd-HHmmss')
New-Item -ItemType Directory -Path $runDirectory | Out-Null
$server = $null
$jarPath = 'build/latency-verification/threadflow-1.0.0.jar'
$rows = @()
try {
    $server = Start-Process java -ArgumentList @('-jar',$jarPath,"--server.port=$Port",'--debug=false','--threadflow.executor.workers=32','--threadflow.executor.queue-capacity=500') -WindowStyle Hidden -PassThru -RedirectStandardOutput "$runDirectory/server.log" -RedirectStandardError "$runDirectory/server-error.log"
    $ready = $false
    for ($attempt = 0; $attempt -lt 120; $attempt++) {
        if ($server.HasExited) { throw 'Server exited; inspect logs' }
        try { $ready = (Invoke-RestMethod "http://localhost:$Port/api/health" -TimeoutSec 2).status -eq 'UP' } catch { }
        if ($ready) { break }
        Start-Sleep -Milliseconds 500
    }
    if (-not $ready) { throw 'Server startup timed out' }
    $metrics = Invoke-RestMethod "http://localhost:$Port/api/mock/nonblocking/metrics"
    if ($metrics.configuredWorkers -ne 32 -or $metrics.outstandingLimit -ne 532) { throw 'Unexpected server capacity' }
    $metrics | ConvertTo-Json | Set-Content "$runDirectory/server-config.json"
    for ($trial = 1; $trial -le $Trials; $trial++) {
        $modes = if ($trial % 2 -eq 1) { @('baseline','tuned-server','optimized-server') } else { @('optimized-server','tuned-server','baseline') }
        foreach ($mode in $modes) {
            $destination = "$runDirectory/trial-$trial-$mode"
            & java '-Dloader.main=com.threadflow.benchmark.BenchmarkCli' -cp $jarPath org.springframework.boot.loader.launch.PropertiesLauncher "--mode=$mode" "--requests=$Requests" "--concurrency=$Concurrency" '--delay-ms=5' "--warmup-requests=$WarmupRequests" "--base-url=http://localhost:$Port" "--reports-dir=$destination"
            if ($LASTEXITCODE -ne 0) { throw "Failed requests or incomplete benchmark: trial $trial $mode" }
            $summaryFile = Get-ChildItem -LiteralPath $destination -Filter '*-summary.json' | Select-Object -First 1
            $summary = Get-Content -Raw -LiteralPath $summaryFile.FullName | ConvertFrom-Json
            if (-not $summary.complete -or $summary.successfulRequests -ne $Requests) { throw 'Request accounting failed' }
            $rows += [pscustomobject]@{Trial=$trial;Mode=$mode;Success=$summary.successfulRequests;RPS=$summary.successfulRequestsPerSecond;P95ms=$summary.successfulLatency.p95Ms;P99ms=$summary.successfulLatency.p99Ms}
        }
    }
    $rows | Export-Csv -NoTypeInformation "$runDirectory/comparison.csv"
    $rows | Format-Table -AutoSize
    & "$PSScriptRoot/Test-LatencyReport.ps1" -ReportDirectory $runDirectory -P99TargetMs $P99TargetMs
    Write-Host "Reports: $runDirectory"
} finally {
    if ($null -ne $server -and -not $server.HasExited) { Stop-Process -Id $server.Id }
}
