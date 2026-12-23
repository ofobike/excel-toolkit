#requires -Version 5.1
<#
.SYNOPSIS
    重建 PostgreSQL 容器（pgvector 版本），用于 LangChain4j RAG 学习。

.DESCRIPTION
    1. 确保 excel-net 网络存在
    2. 删除同名旧容器（postgre），保留数据卷
    3. 启动 pgvector/pgvector:pg16 容器
    4. 等待数据库就绪
    5. 创建 vector 扩展
    6. 输出验证命令

.EXAMPLE
    pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/setup-pgvector.ps1

.EXAMPLE
    # 清空已有向量卷，彻底重新初始化
    docker rm -f postgre
    docker volume rm pgvector-pgdata
    pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/setup-pgvector.ps1
#>
[CmdletBinding()]
param(
    [string]$ContainerName = "postgre",
    [string]$NetworkName   = "excel-net",
    [string]$VolumeName    = "pgvector-pgdata",
    [string]$DbName        = "excel_toolkit",
    [string]$DbUser        = "postgres",
    [string]$DbPassword    = "postgres",
    [int]$HostPort         = 5430,
    [string]$Image         = "pgvector/pgvector:pg16",
    [switch]$SkipExtension
)

$ErrorActionPreference = "Stop"

Write-Host "==> 检查 Docker 网络: $NetworkName"
$network = docker network ls --filter "name=^/$NetworkName$" --format "{{.Name}}"
if (-not $network) {
    docker network create $NetworkName | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "创建 Docker 网络失败: $NetworkName" }
    Write-Host "    已创建网络 $NetworkName"
} else {
    Write-Host "    网络已存在"
}

Write-Host "==> 删除旧容器: $ContainerName"
$existing = docker ps -a --filter "name=^/$ContainerName$" --format "{{.Names}}"
if ($existing) {
    docker rm -f $ContainerName | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "删除旧容器失败: $ContainerName" }
    Write-Host "    已删除旧容器"
} else {
    Write-Host "    没有旧容器，跳过"
}

Write-Host "==> 启动 PostgreSQL (pgvector): $Image"
docker run -d --name $ContainerName `
    --network $NetworkName `
    -p "${HostPort}:5432" `
    -e "POSTGRES_USER=$DbUser" `
    -e "POSTGRES_PASSWORD=$DbPassword" `
    -e "POSTGRES_DB=$DbName" `
    -v "${VolumeName}:/var/lib/postgresql/data" `
    --restart unless-stopped `
    $Image | Out-Null
if ($LASTEXITCODE -ne 0) { throw "启动 PostgreSQL 容器失败" }

Write-Host "==> 等待数据库就绪..."
$ready = $false
for ($i = 0; $i -lt 30; $i++) {
    docker exec $ContainerName pg_isready -U $DbUser -d $DbName *> $null
    if ($LASTEXITCODE -eq 0) {
        $ready = $true
        break
    }
    Start-Sleep -Seconds 2
}
if (-not $ready) {
    docker logs --tail 50 $ContainerName
    throw "PostgreSQL 60 秒内未就绪"
}
Write-Host "    数据库已就绪"

if (-not $SkipExtension) {
    Write-Host "==> 创建 vector 扩展"
    docker exec $ContainerName psql -U $DbUser -d $DbName -c "CREATE EXTENSION IF NOT EXISTS vector;"
    if ($LASTEXITCODE -ne 0) { throw "创建 vector 扩展失败" }
}

Write-Host "==> 验证"
docker exec $ContainerName psql -U $DbUser -d $DbName -c "\dx"
docker exec $ContainerName psql -U $DbUser -d $DbName -c "SELECT version();"

Write-Host ""
Write-Host "PostgreSQL 已启动: $ContainerName | host=localhost:$HostPort | db=$DbName | user=$DbUser"
Write-Host "下一步：重新构建后端镜像并重建容器，让 Flyway 执行 V1~V5 建表："
Write-Host "  cd E:\AI\excel-toolkit"
Write-Host "  mvn -DskipTests clean package"
Write-Host "  docker build -t excel-toolkit:1.0 ."
Write-Host "  docker rm -f excel-backend"
Write-Host "  # 再按 DEPLOY.md 2.5 步执行 docker run"
Write-Host "验证表："
Write-Host "  docker exec $ContainerName psql -U $DbUser -d $DbName -c '\dt'"
