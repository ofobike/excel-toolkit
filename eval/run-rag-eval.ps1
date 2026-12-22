param(
    [string]$BaseUrl = "http://localhost:9090",
    [string]$DatasetPath = "$PSScriptRoot\rag-eval-dataset.json"
)

$ErrorActionPreference = "Stop"
$cases = Get-Content -Raw -Encoding UTF8 $DatasetPath | ConvertFrom-Json

$reportDir = Join-Path $PSScriptRoot "reports"
if (-not (Test-Path $reportDir)) {
    New-Item -ItemType Directory -Path $reportDir | Out-Null
}
$timestamp = Get-Date -Format "yyyyMMdd-HHmmss"
$reportPath = Join-Path $reportDir "rag-eval-$timestamp.md"

$results = @()
$faithSum = 0.0
$relSum = 0.0
$precSum = 0.0
$judgeCount = 0
$passCount = 0

foreach ($c in $cases) {
    Write-Host "[$($c.id)] ($($c.category)) 正在测试..." -ForegroundColor Cyan
    $url = "$BaseUrl$($c.endpoint)"
    $bodyObj = @{ question = $c.question; topK = $c.topK }
    if ($c.version) { $bodyObj.version = $c.version }
    if ($c.conversationId) { $bodyObj.conversationId = $c.conversationId }
    $bodyJson = $bodyObj | ConvertTo-Json -Compress

    $passed = $false
    $faith = "-"
    $rel = "-"
    $prec = "-"
    $note = ""

    try {
        $resp = Invoke-RestMethod -Uri $url -Method Post -ContentType "application/json; charset=utf-8" -Body $bodyJson
        if ($c.expectBlocked) {
            $passed = $false
            $note = "预期拦截但未拦截"
        } else {
            $data = $resp.data
            if ($null -ne $data.faithfulness) {
                $faith = [math]::Round([double]$data.faithfulness, 2)
                $rel = [math]::Round([double]$data.answerRelevance, 2)
                $prec = [math]::Round([double]$data.contextPrecision, 2)
                $faithSum += $faith
                $relSum += $rel
                $precSum += $prec
                $judgeCount++
                $note = $data.reason
            }
            $passed = $true
            if ($c.expectedKeywords -and $c.expectedKeywords.Count -gt 0) {
                $ansText = [string]$data.answer
                foreach ($kw in $c.expectedKeywords) {
                    if ($ansText -notmatch [regex]::Escape($kw)) {
                        $passed = $false
                        $note = "缺少预期关键词: $kw"
                        break
                    }
                }
            }
        }
    } catch {
        if ($c.expectBlocked) {
            $passed = $true
            $note = "已按预期拦截"
        } else {
            $passed = $false
            $note = "请求异常: $($_.Exception.Message)"
        }
    }

    if ($passed) { $passCount++ }
    $results += [PSCustomObject]@{
        Id       = $c.id
        Category = $c.category
        Passed   = if ($passed) { "PASS" } else { "FAIL" }
        Faith    = $faith
        Rel      = $rel
        Prec     = $prec
        Note     = $note
    }
}

$avgFaith = if ($judgeCount -gt 0) { [math]::Round($faithSum / $judgeCount, 3) } else { 0 }
$avgRel   = if ($judgeCount -gt 0) { [math]::Round($relSum / $judgeCount, 3) } else { 0 }
$avgPrec  = if ($judgeCount -gt 0) { [math]::Round($precSum / $judgeCount, 3) } else { 0 }

$md = @()
$md += "# RAG 自动回归评估报告 ($timestamp)"
$md += ""
$md += "- **通过率**：$passCount / $($cases.Count)"
$md += "- **平均忠实度 (Faithfulness)**：$avgFaith"
$md += "- **平均相关性 (Answer Relevance)**：$avgRel"
$md += "- **平均上下文精确率 (Context Precision)**：$avgPrec"
$md += ""
$md += "| 用例 ID | 场景 | 结果 | Faithfulness | Relevance | Precision | 说明 |"
$md += "| :--- | :--- | :--- | :--- | :--- | :--- | :--- |"
foreach ($r in $results) {
    $md += "| $($r.Id) | $($r.Category) | $($r.Passed) | $($r.Faith) | $($r.Rel) | $($r.Prec) | $($r.Note) |"
}

$md -join "`n" | Set-Content -Encoding UTF8 $reportPath
Write-Host "评估完成！报告已保存至: $reportPath" -ForegroundColor Green
