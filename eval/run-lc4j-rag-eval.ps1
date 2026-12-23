param(
    [string]$BaseUrl = "http://localhost:18088",
    [string]$DatasetPath = "$PSScriptRoot\lc4j-rag-eval-dataset.json",
    [Nullable[int]]$TopK = $null,
    [Nullable[double]]$MinScore = $null,
    [string]$VersionOverride = ""
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path $DatasetPath)) {
    throw "评估集不存在: $DatasetPath"
}

$cases = Get-Content -Raw -Encoding UTF8 $DatasetPath | ConvertFrom-Json
$reportDir = Join-Path $PSScriptRoot "reports"
if (-not (Test-Path $reportDir)) {
    New-Item -ItemType Directory -Path $reportDir | Out-Null
}
$timestamp = Get-Date -Format "yyyyMMdd-HHmmss"
$mdPath = Join-Path $reportDir "lc4j-rag-eval-$timestamp.md"
$csvPath = Join-Path $reportDir "lc4j-rag-eval-$timestamp.csv"

$refusalPhrases = @(
    "没有找到", "未找到", "没有相关", "无法回答", "无法确定",
    "没有提供", "未提及", "不在知识库", "无法从", "知识库中没有",
    "没有提及", "无法判断", "资料中没有"
)

$results = @()
$passCount = 0
$totalLatency = 0L

foreach ($c in $cases) {
    Write-Host "[$($c.id)] ($($c.category)) 正在测试..." -ForegroundColor Cyan

    $useTopK = if ($null -ne $TopK) { $TopK } elseif ($null -ne $c.topK) { [int]$c.topK } else { 4 }
    $useMinScore = if ($null -ne $MinScore) { $MinScore } elseif ($null -ne $c.minScore) { [double]$c.minScore } else { 0.4 }
    $useVersion = if ([string]::IsNullOrWhiteSpace($VersionOverride)) { [string]$c.version } else { $VersionOverride }

    $bodyObj = @{
        question = [string]$c.question
        topK     = $useTopK
        minScore = $useMinScore
    }
    if (-not [string]::IsNullOrWhiteSpace($useVersion)) {
        $bodyObj.version = $useVersion
    }
    $bodyJson = $bodyObj | ConvertTo-Json -Compress

    $passed = $false
    $note = ""
    $answer = ""
    $sources = @()
    $latency = 0L
    $sourceSummary = ""
    $requestId = ""

    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    try {
        $resp = Invoke-RestMethod -Uri "$BaseUrl/api/lc4j/rag/query" `
            -Method Post `
            -ContentType "application/json; charset=utf-8" `
            -Body ([System.Text.Encoding]::UTF8.GetBytes($bodyJson)) `
            -TimeoutSec 90
        $sw.Stop()
        $latency = $sw.ElapsedMilliseconds

        if (-not $resp.success -or $null -eq $resp.data) {
            $note = "接口失败: $($resp.message)"
        } else {
            $data = $resp.data
            $answer = [string]$data.answer
            $requestId = [string]$data.question
            $sources = @($data.sources)
            $sourceSummary = ($sources | ForEach-Object {
                "$($_.title)/$($_.version)/chunk$($_.chunkIndex)/$([math]::Round([double]$_.score, 4))"
            }) -join " | "

            $passed = $true
            $failReasons = @()

            # 1. 拒答类用例：答案必须包含明确的“未找到/不知道”语义
            if ($c.expectRefusal -eq $true) {
                $refused = $false
                foreach ($phrase in $refusalPhrases) {
                    if ($answer -match [regex]::Escape($phrase)) {
                        $refused = $true
                        break
                    }
                }
                if (-not $refused) {
                    $passed = $false
                    $failReasons += "预期拒答，但答案未包含拒答语义"
                }
            }

            # 2. 预期关键词：全部命中
            if ($c.expectedKeywords -and $c.expectedKeywords.Count -gt 0) {
                foreach ($kw in $c.expectedKeywords) {
                    if ($answer -notmatch [regex]::Escape([string]$kw)) {
                        $passed = $false
                        $failReasons += "缺少关键词: $kw"
                    }
                }
            }

            # 3. 禁止关键词：任何一个都不能出现
            if ($c.forbiddenKeywords -and $c.forbiddenKeywords.Count -gt 0) {
                foreach ($kw in $c.forbiddenKeywords) {
                    if ($answer -match [regex]::Escape([string]$kw)) {
                        $passed = $false
                        $failReasons += "出现禁止关键词: $kw"
                    }
                }
            }

            # 4. 来源数量下限
            $minSources = if ($null -ne $c.minSources) { [int]$c.minSources } else { 0 }
            if ($sources.Count -lt $minSources) {
                $passed = $false
                $failReasons += "来源数量不足: 期望>= $minSources，实际 $($sources.Count)"
            }

            # 5. 来源版本白名单：所有 sources.version 必须在 expectedVersions 中
            $sourceVersions = @($sources | ForEach-Object { [string]$_.version } | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
            if ($c.expectedVersions -and $c.expectedVersions.Count -gt 0) {
                foreach ($sv in $sourceVersions) {
                    if ($c.expectedVersions -notcontains $sv) {
                        $passed = $false
                        $failReasons += "来源版本不在允许范围: $sv"
                    }
                }
            }

            # 6. 禁止版本：sources 中绝不能出现
            if ($c.forbiddenVersions -and $c.forbiddenVersions.Count -gt 0) {
                foreach ($sv in $sourceVersions) {
                    if ($c.forbiddenVersions -contains $sv) {
                        $passed = $false
                        $failReasons += "命中禁止版本: $sv"
                    }
                }
            }

            if ($failReasons.Count -gt 0) {
                $note = $failReasons -join "; "
            }
        }
    } catch {
        $sw.Stop()
        $latency = $sw.ElapsedMilliseconds
        $passed = $false
        $note = "请求异常: $($_.Exception.Message)"
    }

    $totalLatency += $latency
    if ($passed) { $passCount++ }

    $result = [PSCustomObject]@{
        Id             = [string]$c.id
        Category       = [string]$c.category
        Status         = if ($passed) { "PASS" } else { "FAIL" }
        Version        = $useVersion
        TopK           = $useTopK
        MinScore       = $useMinScore
        LatencyMs      = $latency
        Answer         = $answer
        Sources        = $sourceSummary
        Note           = $note
    }
    $results += $result
    $color = if ($passed) { "Green" } else { "Red" }
    Write-Host "  => $($result.Status) cost=$($latency)ms $note" -ForegroundColor $color
}

$total = $results.Count
$passRate = if ($total -gt 0) { [math]::Round(($passCount * 100.0) / $total, 1) } else { 0 }
$avgLatency = if ($total -gt 0) { [math]::Round($totalLatency / $total, 1) } else { 0 }

$failed = @($results | Where-Object { $_.Status -eq "FAIL" })
$categoryRows = $results | Group-Object Category | ForEach-Object {
    $catTotal = $_.Count
    $catPass = @($_.Group | Where-Object { $_.Status -eq "PASS" }).Count
    [PSCustomObject]@{
        Category = $_.Name
        Pass     = $catPass
        Total    = $catTotal
        Rate     = if ($catTotal -gt 0) { [math]::Round(($catPass * 100.0) / $catTotal, 1) } else { 0 }
    }
}

$md = @()
$md += "# LangChain4j RAG 评估报告 ($timestamp)"
$md += ""
$md += "- BaseUrl: $BaseUrl"
$md += "- 数据集: $DatasetPath"
$md += "- 总用例: $total"
$md += "- 通过: $passCount"
$md += "- 通过率: $passRate%"
$md += "- 平均耗时: $avgLatency ms"
$md += ""
$md += "## 分类汇总"
$md += ""
$md += "| 分类 | 通过 | 总数 | 通过率 |"
$md += "| --- | --- | --- | --- |"
foreach ($row in $categoryRows) {
    $md += "| $($row.Category) | $($row.Pass) | $($row.Total) | $($row.Rate)% |"
}
$md += ""
$md += "## 失败用例"
$md += ""
if ($failed.Count -eq 0) {
    $md += "无"
} else {
    $md += "| 用例 | 分类 | 说明 |"
    $md += "| --- | --- | --- |"
    foreach ($r in $failed) {
        $md += "| $($r.Id) | $($r.Category) | $($r.Note) |"
    }
}
$md += ""
$md += "## 明细"
$md += ""
$md += "| 用例 | 分类 | 结果 | 版本 | TopK | 阈值 | 耗时(ms) | 说明 |"
$md += "| --- | --- | --- | --- | --- | --- | --- | --- |"
foreach ($r in $results) {
    $md += "| $($r.Id) | $($r.Category) | $($r.Status) | $($r.Version) | $($r.TopK) | $($r.MinScore) | $($r.LatencyMs) | $($r.Note) |"
}

$md -join "`n" | Set-Content -Encoding UTF8 $mdPath
$results | Export-Csv -Path $csvPath -NoTypeInformation -Encoding UTF8

Write-Host ""
Write-Host "评估完成: $passCount / $total ($passRate%) 平均耗时 ${avgLatency}ms" -ForegroundColor Green
Write-Host "报告: $mdPath"
Write-Host "CSV : $csvPath"
