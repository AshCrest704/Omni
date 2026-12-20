#requires -Version 5.1
<#
.SYNOPSIS
    从 GitHub Actions 拉取 FFmpegKitNext 的 Android AAR 到本地 Maven 仓库。

.DESCRIPTION
    `arthenica/ffmpeg-kit-next` 是 FFmpegKit 的官方延续，但**不发布任何预编译产物**，
    必须自行构建。本仓库的 Android CI（.github/workflows/ci.yml 的 ffmpeg-kit-next job）
    会在 runner 上构建，并把「本地 Maven 仓库 zip」作为 artifact 上传
    （artifact 名：ffmpeg-kit-next-android-maven）。

    本脚本下载该 artifact 并解压到 `third_party/maven`，`core` 模块把该目录注册为
    本地 Maven 仓库，于是 `com.arthenica:ffmpeg-kit-next:9.0.2` 能像普通依赖一样解析。

    产物不入 git（13 MB 二进制 + 每次重构都会变），新克隆仓库或升级版本后
    重跑本脚本即可；缺失时 Gradle 会直接报「Could not find
    com.arthenica:ffmpeg-kit-next」，而不是莫名「找不到符号」。

.PARAMETER RunId
    指定 CI run id。省略时自动取最近一次成功的 Android CI run。

.PARAMETER Destination
    解压目标目录，默认 `<repo>/third_party/maven`。

.EXAMPLE
    pwsh -File tools/fetch-ffmpeg-kit-next.ps1

.NOTES
    需要已登录的 GitHub CLI（`gh auth login`），或设置环境变量 GH_TOKEN。
#>
[CmdletBinding()]
param(
    [string]$RunId,
    [string]$Destination = (Join-Path $PSScriptRoot '..\third_party\maven'),
    [string]$Repo = 'AshCrest704/Omni',
    [string]$Workflow = 'ci.yml',
    [string]$ArtifactName = 'ffmpeg-kit-next-android-maven'
)

$ErrorActionPreference = 'Stop'

$gh = Get-Command gh -ErrorAction SilentlyContinue
if (-not $gh) {
    throw '需要 GitHub CLI（gh）。安装后执行 gh auth login；或改用仓库 CI 页面手动下载 artifact。'
}

$Destination = [System.IO.Path]::GetFullPath($Destination)
$target = Join-Path $Destination 'com\arthenica\ffmpeg-kit-next'
if (Test-Path $target) {
    Write-Host "已存在：$target"
    Write-Host '如需重新拉取，请先删除该目录。'
    exit 0
}

if (-not $RunId) {
    Write-Host "查找最近一次成功的 $Workflow 运行…"
    $RunId = & $gh.Source run list --repo $Repo --workflow $Workflow --status success --limit 1 --json databaseId --jq '.[0].databaseId'
    if (-not $RunId) { throw "没有找到成功的 $Workflow 运行记录。" }
}
Write-Host "使用 run：$RunId"

$tmpDir = Join-Path ([System.IO.Path]::GetTempPath()) "ffmpeg-kit-next-$([System.Guid]::NewGuid().ToString('N'))"
New-Item -ItemType Directory -Path $tmpDir -Force | Out-Null
try {
    & $gh.Source run download $RunId --repo $Repo --name $ArtifactName --dir $tmpDir
    if ($LASTEXITCODE -ne 0) { throw 'artifact 下载失败（该 run 可能已过期，artifact 默认保留 90 天）。' }

    $zip = Get-ChildItem $tmpDir -Recurse -Filter '*.zip' | Select-Object -First 1
    if (-not $zip) { throw "下载目录里没有 zip：$tmpDir" }
    Write-Host "下载完成：$($zip.Name)  $([math]::Round($zip.Length / 1MB, 1)) MB"

    New-Item -ItemType Directory -Path $Destination -Force | Out-Null
    Expand-Archive -Path $zip.FullName -DestinationPath $Destination -Force
    Write-Host "已解压到：$Destination"

    if (-not (Test-Path $target)) {
        throw "解压后未找到 $target，artifact 结构可能已变化。"
    }
    Write-Host '完成。Gradle 会自动从 third_party/maven 解析 FFmpegKitNext。'
}
finally {
    Remove-Item $tmpDir -Recurse -Force -ErrorAction SilentlyContinue
}
