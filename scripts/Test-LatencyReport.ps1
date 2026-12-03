param(
    [Parameter(Mandatory=$true)][string]$ReportDirectory,
    [ValidateRange(0.001,300000)][double]$P99TargetMs = 83.29
)
$ErrorActionPreference = 'Stop'
function Median($values) {
    $sorted = @($values | ForEach-Object { [double]$_ } | Sort-Object)
    $middle = [int][Math]::Floor($sorted.Count / 2)
    if ($sorted.Count % 2) { return $sorted[$middle] }
    return ($sorted[$middle-1] + $sorted[$middle]) / 2
}
$rows = @(Import-Csv -LiteralPath (Join-Path $ReportDirectory 'comparison.csv'))
$medians = foreach ($mode in @('baseline','tuned-server','optimized-server')) {
    $samples = @($rows | Where-Object Mode -eq $mode)
    if ($samples.Count -eq 0) { throw "Missing samples: $mode" }
    [pscustomobject]@{Mode=$mode;MedianRPS=(Median $samples.RPS);MedianP95ms=(Median $samples.P95ms);MedianP99ms=(Median $samples.P99ms)}
}
$summaries = @(Get-ChildItem -LiteralPath $ReportDirectory -Recurse -Filter '*-summary.json' | ForEach-Object { Get-Content -Raw -LiteralPath $_.FullName | ConvertFrom-Json })
if ($summaries.Count -ne $rows.Count) { throw 'Summary/CSV counts differ' }
foreach ($summary in $summaries) {
    if (-not $summary.complete -or $summary.successfulRequests -ne $summary.configuration.requests -or
        $summary.httpErrors -ne 0 -or $summary.rejectedRequests -ne 0 -or $summary.timeoutFailures -ne 0 -or $summary.transportFailures -ne 0) {
        throw 'A trial contains failures or incomplete accounting'
    }
}
$before = ($medians | Where-Object Mode -eq 'tuned-server').MedianP99ms
$after = ($medians | Where-Object Mode -eq 'optimized-server').MedianP99ms
$result = [pscustomobject]@{
    Workers=32;Requests=$summaries[0].configuration.requests;Concurrency=$summaries[0].configuration.concurrency
    DelayMs=$summaries[0].configuration.delayMs;WarmupRequests=$summaries[0].configuration.warmupRequests
    Trials=@($rows | Where-Object Mode -eq 'optimized-server').Count
    Medians=@($medians);P99ReductionPercent=(100 * ($before-$after) / $before);P99Improved=($after -lt $before)
    P99TargetMs=$P99TargetMs;P99TargetMet=($after -le $P99TargetMs);AllRequestsSuccessful=$true
}
$result | ConvertTo-Json -Depth 5 | Set-Content (Join-Path $ReportDirectory 'verification.json')
$medians | Format-Table -AutoSize
Write-Host "P99 target: $P99TargetMs ms; measured: $after ms; target met: $($result.P99TargetMet)"
Write-Host "Same-session P99 reduction: $($result.P99ReductionPercent)% ; improved: $($result.P99Improved)"
if (-not $result.P99Improved) { Write-Host 'No same-session P99 improvement was demonstrated. Compare P95 and throughput separately.' }
if (-not $result.P99TargetMet) { throw 'Measured median P99 missed the requested target; inspect the reports.' }
