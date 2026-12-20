param(
    [string]$BaseUrl = "http://localhost:8088",
    [string]$TestFile = "",
    [int]$TopK = 4,
    [string]$OutFile = ""
)

$ErrorActionPreference = "Stop"

# 默认测试集：scripts 目录的上一级 rag-eval.json
if ([string]::IsNullOrWhiteSpace($TestFile)) {
    $projectRoot = Split-Path -Parent $PSScriptRoot
    $TestFile = Join-Path $projectRoot "rag-eval.json"
}

Write-Host "使用测试集: $TestFile"

if (-not (Test-Path -LiteralPath $TestFile)) {
    Write-Error "测试集文件不存在: $TestFile"
    exit 1
}

if ([string]::IsNullOrWhiteSpace($OutFile)) {
    $OutFile = "rag-eval-result-$(Get-Date -Format 'yyyyMMdd-HHmmss').csv"
}

$cases = Get-Content -Raw -Encoding UTF8 -LiteralPath $TestFile | ConvertFrom-Json
$results = New-Object System.Collections.Generic.List[object]
$passCount = 0

foreach ($c in $cases) {
    $body = @{ question = [string]$c.question; topK = $TopK } | ConvertTo-Json -Compress
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    try {
        $resp = Invoke-RestMethod -Uri "$BaseUrl/api/rag/query" -Method Post `
            -ContentType "application/json; charset=utf-8" `
            -Body ([System.Text.Encoding]::UTF8.GetBytes($body)) -TimeoutSec 90
        $sw.Stop()

        $answer = [string]$resp.data.answer
        $sources = @($resp.data.sources | Where-Object { $_ -ne $null })
        $sourceText = ($sources | ForEach-Object { [string]$_.snippet }) -join " "
        $searchText = ($answer + " " + $sourceText).ToLower()

        $keywordHit = $false
        foreach ($kw in @($c.expectedKeywords)) {
            if ($searchText.Contains(([string]$kw).ToLower())) {
                $keywordHit = $true
                break
            }
        }

        $sourceOk = $(if ($c.expectSource -eq $false) { $sources.Count -eq 0 } else { $sources.Count -gt 0 })
        $ok = $keywordHit -and $sourceOk
        if ($ok) { $passCount++ }

        $topScore = $(if ($sources.Count -gt 0) { $sources[0].score } else { $null })
        $result = [pscustomobject]@{
            id          = $c.id
            question    = $c.question
            pass        = $ok
            keywordHit  = $keywordHit
            sourceOk    = $sourceOk
            sources     = $sources.Count
            topScore    = $topScore
            latencyMs   = $sw.ElapsedMilliseconds
            answer      = $answer
        }
        $results.Add($result)

        $mark = $(if ($ok) { "PASS" } else { "FAIL" })
        Write-Host ("[{0}] {1} sources={2} topScore={3} latency={4}ms  {5}" -f `
            $mark, $c.id, $sources.Count, $topScore, $sw.ElapsedMilliseconds, $c.question)
    }
    catch {
        $sw.Stop()
        $result = [pscustomobject]@{
            id          = $c.id
            question    = $c.question
            pass        = $false
            keywordHit  = $false
            sourceOk    = $false
            sources     = 0
            topScore    = $null
            latencyMs   = $sw.ElapsedMilliseconds
            answer      = "ERROR: $($_.Exception.Message)"
        }
        $results.Add($result)
        Write-Host ("[ERROR] {0} {1} -> {2}" -f $c.id, $c.question, $_.Exception.Message)
    }
}

$total = @($cases).Count
$rate = $(if ($total -gt 0) { [math]::Round($passCount * 100.0 / $total, 1) } else { 0 })
$avgLatency = 0
if ($results.Count -gt 0) {
    $avgLatency = [math]::Round(($results | Measure-Object latencyMs -Average).Average, 0)
}

Write-Host ""
Write-Host "========== 汇总 =========="
Write-Host "TopK=$TopK  用例=$total  通过=$passCount  通过率=$rate%  平均耗时=${avgLatency}ms"
$results | Export-Csv -NoTypeInformation -Encoding UTF8 -Path $OutFile
Write-Host "明细已导出: $OutFile"