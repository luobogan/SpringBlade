<#
  .SYNOPSIS
   把 Flowable 8.1.0 各模块的 jar + pom 连同父 POM 装进本地 Maven 仓库。
   仓库中已存在对应制品时跳过（按 jar 文件名解析 artifactId/version 定位），可加 -Force 强制重装。
   -VerifyPatch 只校验、不安装：检查 patch 关键类中是否含 BLADE-PATCH 标记。
#>
param(
  [switch]$Force,
  [switch]$VerifyPatch,
  [string]$Repo = "D:\project\springbladeandreact\flowable-engine",
  [string]$LocalRepo = "D:\project\mavenLib"
)

$repo = $Repo
$root = Join-Path $repo "pom.xml"
$localRepo = $LocalRepo                                  # Maven 本地仓库根
$m2        = Join-Path $localRepo "org\flowable"         # Flowable 制品所在目录

if (-not (Test-Path $root)) { Write-Error "Flowable 源码不存在: $root"; exit 1 }

# patch 校验：从补丁关键 class 中找 BLADE-PATCH 标记
if ($VerifyPatch) {
    $checks = @(
        @{ Jar = "flowable-engine-common"; Class = "org/flowable/common/engine/impl/db/DbSqlSessionFactory.class" },
        @{ Jar = "flowable-engine-common"; Class = "org/flowable/common/engine/cfg/multitenant/TenantAwareDataSource.class" },
        @{ Jar = "flowable-job-service";   Class = "org/flowable/job/service/asyncexecutor/ExecuteAsyncRunnable.class" }
    )
    foreach ($c in $checks) {
        $jarPath = Join-Path $m2 ("{0}\8.1.0-SNAPSHOT\{0}-8.1.0-SNAPSHOT.jar" -f $c.Jar)
        if (-not (Test-Path $jarPath)) { Write-Host "MISSING: $jarPath"; continue }
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $zip = [System.IO.Compression.ZipFile]::OpenRead($jarPath)
        try {
            $entry = $zip.Entries | Where-Object { $_.FullName -eq $c.Class } | Select-Object -First 1
            if (-not $entry) { Write-Host "NOCLASS: $($c.Jar)!$($c.Class)"; continue }
            $reader = New-Object System.IO.StreamReader($entry.Open())
            try { $bytes = [byte[]]::new($entry.Length); [void]$reader.BaseStream.Read($bytes,0,$entry.Length) } finally { $reader.Dispose() }
            $text = [System.Text.Encoding]::ASCII.GetString($bytes)
            if ($text -match "BLADE-PATCH") { Write-Host "PATCHED: $($c.Jar)!$($c.Class)" }
            else { Write-Host "STOCK  : $($c.Jar)!$($c.Class)  (无 BLADE-PATCH 标记，可能未打补丁)" }
        } finally { $zip.Dispose() }
    }
    Write-Host "=== VERIFY DONE ==="
    exit 0
}

function Install-Artifact($jar) {
    $moduleDir = (Get-Item $jar).Directory.Parent.FullName
    $pomPath = Join-Path $moduleDir "pom.xml"
    if (-not (Test-Path $pomPath)) { Write-Host "SKIP(no pom): $jar"; return }

    # 由文件名推导 artifactId / version，定位 .m2 中已装制品
    $base = [System.IO.Path]::GetFileNameWithoutExtension($jar)  # flowable-foo-8.1.0-SNAPSHOT
    if ($base -notmatch '^(.*?)-(\d+\.\d+\.\d+(?:-SNAPSHOT)?)$') {
        Write-Host "SKIP(cannot parse): $jar"; return
    }
    $artifactId, $version = $Matches[1], $Matches[2]
    $target = Join-Path $m2 $artifactId $version "$artifactId-$version.jar"

    if (-not $Force -and (Test-Path $target)) { Write-Host "SKIP(already): $artifactId-$version"; return }

    & mvn install:install-file "-Dfile=$jar" "-DpomFile=$pomPath" "-DlocalRepositoryPath=$localRepo" 2>&1 | Out-Null
    if ($LASTEXITCODE -eq 0) { Write-Host "OK   : $artifactId-$version" } else { Write-Host "FAIL : $artifactId-$version (exit $LASTEXITCODE)" }
}

# 1) 父 POM（flowable-root）
$rootTarget = Join-Path $m2 "flowable-root" "8.1.0-SNAPSHOT" "flowable-root-8.1.0-SNAPSHOT.pom"
if (-not $Force -and (Test-Path $rootTarget)) {
    Write-Host "SKIP(already): flowable-root-8.1.0-SNAPSHOT"
} else {
    & mvn install:install-file "-Dfile=$root" "-DpomFile=$root" "-DlocalRepositoryPath=$localRepo" 2>&1 | Out-Null
    Write-Host ("PARENT exit={0}" -f $LASTEXITCODE)
}

# 2) 所有模块 jar + pom
Get-ChildItem -Path (Join-Path $repo "modules") -Recurse -Include "flowable-*.jar" |
    Where-Object { $_.Name -notmatch "sources|javadoc" } |
    ForEach-Object { Install-Artifact $_.FullName }

Write-Host "=== DONE ==="
