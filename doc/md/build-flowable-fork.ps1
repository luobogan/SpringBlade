<#
 .SYNOPSIS
   构建 SpringBlade Flowable fork 并同步到 SpringBlade 项目使用的 Maven 仓库。
   前置：flowable-engine 仓库切换到 blade/flowable-8.1.x-springblade 分支。
#>
param(
  [string]$ForkRepo = "D:\project\springbladeandreact\flowable-engine",
  [string]$BladeToolRepo = "D:\project\springbladeandreact\blade-tool",
  [string]$LocalRepo = "D:\project\mavenLib",
  [switch]$SkipEngineBuild
)

$ErrorActionPreference = "Stop"

Write-Host "=== BLADE-PATCH fork build ==="
$branch = & git -C $ForkRepo branch --show-current
if ($branch -ne "blade/flowable-8.1.x-springblade") {
    Write-Error "Fork 分支不正确: $branch (期望 blade/flowable-8.1.x-springblade)"
}

# 0. 检查 BLADE-PATCH 标记
$markers = & git -C $ForkRepo grep -l "BLADE-PATCH" -- '*.java' 2>$null
if (-not $markers) {
    Write-Warning "flowable-engine 源码中无 BLADE-PATCH 标记（本项目通过 SPI 在 blade 侧实现 patch，属正常）"
}

if (-not $SkipEngineBuild) {
    Write-Host "[1/3] 构建 Flowable fork (mvnw, Maven 3.9.12)..."
    Push-Location $ForkRepo
    try { & .\mvnw -DskipTests clean install }
    finally { Pop-Location }
    if ($LASTEXITCODE -ne 0) { Write-Error "Flowable fork 构建失败" }
}

Write-Host "[2/3] 构建 blade-starter-tenant BLADE-PATCH..."
Push-Location $BladeToolRepo
try { & mvn -o -pl blade-starter-tenant clean install -DskipTests }
finally { Pop-Location }
if ($LASTEXITCODE -ne 0) { Write-Error "blade-starter-tenant 构建失败" }

Write-Host "[3/3] 验证 patch 方法..."
$jar = Join-Path $LocalRepo "org\springblade\blade-starter-tenant\5.0.2\blade-starter-tenant-5.0.2.jar"
if (-not (Test-Path $jar)) { Write-Error "jar 不存在: $jar" }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($jar)
try {
    $entry = $zip.Entries | Where-Object { $_.FullName -eq "org/springblade/core/tenant/TenantUtil.class" } | Select-Object -First 1
    $reader = New-Object System.IO.StreamReader($entry.Open())
    try { $bytes = [byte[]]::new($entry.Length); [void]$reader.BaseStream.Read($bytes, 0, $entry.Length) } finally { $reader.Dispose() }
    $text = [System.Text.Encoding]::ASCII.GetString($bytes)
    if ($text -match "setTenantId" -and $text -match "clearTenantId") {
        Write-Host "OK: TenantUtil.setTenantId/clearTenantId 已就位"
    } else {
        Write-Error "TenantUtil patch 方法缺失"
    }
} finally { $zip.Dispose() }

Write-Host "=== DONE ==="
