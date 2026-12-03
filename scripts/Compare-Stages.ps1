param(
    [ValidateRange(1,1000000)][int]$Requests = 50000,
    [ValidateRange(1,1000)][int]$Concurrency = 100,
    [ValidateRange(1024,65535)][int]$Port = 18081,
    [ValidateRange(0,1000000)][int]$WarmupRequests = 5000
)
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
& mvn -q '-Dthreadflow.build.directory=build/stage-comparison' package
if ($LASTEXITCODE -ne 0) { throw 'Build or tests failed' }
$runDirectory = 'reports/comparison-' + (Get-Date -Format 'yyyyMMdd-HHmmss')
New-Item -ItemType Directory -Path $runDirectory | Out-Null
$jarPath = 'build/stage-comparison/threadflow-1.0.0.jar'
foreach ($pool in @(@{Workers=16;Queue=250}, @{Workers=8;Queue=100}, @{Workers=32;Queue=500})) {
    $server = $null
    try {
        if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) { throw "Port $Port is occupied" }
        $label = "workers-$($pool.Workers)-queue-$($pool.Queue)"
        $server = Start-Process java -ArgumentList @('-jar',$jarPath,"--server.port=$Port",'--debug=false',"--threadflow.executor.workers=$($pool.Workers)","--threadflow.executor.queue-capacity=$($pool.Queue)") -WindowStyle Hidden -PassThru -RedirectStandardOutput "$runDirectory/$label-server.log" -RedirectStandardError "$runDirectory/$label-error.log"
        $ready = $false
        for ($try = 0; $try -lt 120; $try++) {
            if ($server.HasExited) { throw 'Server exited; inspect logs' }
            try { $health = Invoke-RestMethod "http://localhost:$Port/api/health" -TimeoutSec 2; $ready = $health.status -eq 'UP' } catch { }
            if ($ready) { break }
            Start-Sleep -Milliseconds 500
        }
        if (-not $ready) { throw 'Server startup timed out' }
        $modes = if ($pool.Workers -eq 16) { @('baseline','async-client','async-server','tuned-server') } elseif ($pool.Workers -eq 32) { @('tuned-server','optimized-server') } else { @('tuned-server') }
        foreach ($mode in $modes) {
            & java '-Dloader.main=com.threadflow.benchmark.BenchmarkCli' -cp $jarPath org.springframework.boot.loader.launch.PropertiesLauncher "--mode=$mode" '--requests=100' "--concurrency=$Concurrency" "--base-url=http://localhost:$Port" "--reports-dir=$runDirectory/smoke-$label"
            if ($LASTEXITCODE -ne 0) { throw 'Smoke run failed' }
            & java '-Dloader.main=com.threadflow.benchmark.BenchmarkCli' -cp $jarPath org.springframework.boot.loader.launch.PropertiesLauncher "--mode=$mode" "--requests=$Requests" "--concurrency=$Concurrency" "--warmup-requests=$WarmupRequests" "--base-url=http://localhost:$Port" "--reports-dir=$runDirectory/$label"
            if ($LASTEXITCODE -ne 0) { throw 'Benchmark incomplete' }
        }
    } finally {
        # Only stop the specific server this script created, after clients have drained.
        if ($null -ne $server -and -not $server.HasExited) { Stop-Process -Id $server.Id }
    }
}
