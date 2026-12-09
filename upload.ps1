#Requires -Version 5.1
<#
    一键推送本仓库到 GitHub，并触发 .github/workflows/android.yml 自动构建。

    用法：
      .\upload.ps1                              # 已配置 origin 时直接推送
      .\upload.ps1 -Repo 用户名/仓库名           # 指定/切换远程仓库（gh 存在时自动建私有仓库）
      .\upload.ps1 -Repo 用户名/仓库名 -Public   # 同上，但建公开仓库
      .\upload.ps1 -Force                        # 没有改动时也生成空提交，强制触发一次构建
      .\upload.ps1 -Branch dev                   # 推到别的分支

    前置：
      1. Git for Windows
      2. 推荐安装 GitHub CLI：winget install GitHub.cli，然后 gh auth login
         没装 gh 也能用，推送时由 Git Credential Manager 弹浏览器授权

    说明：构建产物是 debug 签名 APK，从 Actions 页面的 Artifacts 下载。
#>
[CmdletBinding()]
param(
    [string]$Repo,
    [string]$Branch = "main",
    [string]$CommitMessage,
    [switch]$Public,
    [switch]$Force
)

$ErrorActionPreference = "Stop"
$Root = if ($PSScriptRoot) { $PSScriptRoot } else { (Get-Location).Path }
Set-Location -LiteralPath $Root

function Write-Info([string]$Text) { Write-Host "[*] $Text" -ForegroundColor Cyan }
function Write-Ok([string]$Text) { Write-Host "[+] $Text" -ForegroundColor Green }
function Write-Warn([string]$Text) { Write-Host "[!] $Text" -ForegroundColor Yellow }
function Fail([string]$Text) {
    Write-Host "[x] $Text" -ForegroundColor Red
    exit 1
}

function Get-RepoSlug([string]$Url) {
    if (-not $Url) { return $null }
    $clean = $Url -replace '\.git$', ''
    if ($clean -match 'github\.com[:/](?<slug>[^/]+/[^/]+)$') { return $Matches['slug'] }
    return $null
}

# --- 环境检查 -------------------------------------------------------------
if (-not (Get-Command git -ErrorAction SilentlyContinue)) {
    Fail "没有找到 git。请安装 Git for Windows 后重开终端。"
}

$workflow = Join-Path $Root ".github/workflows/android.yml"
if (-not (Test-Path -LiteralPath $workflow)) {
    Write-Warn "缺少 .github/workflows/android.yml，推上去也不会自动构建。"
}

$hasGh = [bool](Get-Command gh -ErrorAction SilentlyContinue)

# --- 仓库与提交 -----------------------------------------------------------
if (-not (Test-Path -LiteralPath (Join-Path $Root ".git"))) {
    Write-Info "初始化 git 仓库（分支 $Branch）"
    git init -b $Branch 2>$null | Out-Null
    if ($LASTEXITCODE -ne 0) {
        git init | Out-Null
        git checkout -b $Branch | Out-Null
    }
}

$identity = (git config user.email 2>$null)
if ([string]::IsNullOrWhiteSpace($identity)) {
    git config user.email "upload@users.noreply.github.com"
    git config user.name "upload-script"
    Write-Info "已写入本仓库提交身份（不会影响全局配置）"
}

Write-Info "收集改动"
git add -A
$pending = git status --porcelain

if ($pending) {
    $message = if ($CommitMessage) { $CommitMessage } else { "build " + (Get-Date -Format "yyyy-MM-dd HH:mm:ss") }
    git commit -m $message | Out-Null
    Write-Ok "已提交：$message"
} elseif ($Force) {
    git commit --allow-empty -m ("ci " + (Get-Date -Format "yyyy-MM-dd HH:mm:ss")) | Out-Null
    Write-Ok "工作区干净，已生成空提交用于触发构建"
} else {
    Write-Info "工作区干净，没有新提交（要强制触发构建请加 -Force）"
}

# --- 远程仓库 -------------------------------------------------------------
$origin = (git remote get-url origin 2>$null)

if ($Repo) {
    if ($hasGh) {
        gh repo view $Repo 2>$null | Out-Null
        if ($LASTEXITCODE -ne 0) {
            $visibility = if ($Public) { "--public" } else { "--private" }
            Write-Info "gh 创建仓库 $Repo（$visibility）"
            gh repo create $Repo $visibility --source . --remote origin --push
            if ($LASTEXITCODE -ne 0) { Fail "gh repo create 失败：检查 gh auth status" }
            Write-Ok "推送完成"
            Write-Ok "构建进度：https://github.com/$Repo/actions"
            Write-Ok "产物：对应 run -> Artifacts -> WeChatAntiRecall-debug"
            exit 0
        }
    }
    $url = "https://github.com/$Repo.git"
    if ($origin) {
        git remote set-url origin $url
    } else {
        git remote add origin $url
    }
    $origin = $url
    Write-Info "远程仓库：$url"
} elseif (-not $origin) {
    Fail "还没有配置远程仓库。先运行：.\upload.ps1 -Repo 你的用户名/仓库名"
}

# --- 推送 -----------------------------------------------------------------
Write-Info "推送到 origin/$Branch ..."
git push -u origin $Branch
if ($LASTEXITCODE -ne 0) {
    Fail "推送失败：确认 gh auth login 已完成，或仓库确实存在且有写权限。"
}

$slug = Get-RepoSlug $origin
Write-Ok "推送完成"
if ($slug) {
    Write-Ok "构建进度：https://github.com/$slug/actions"
    Write-Ok "产物：对应 run -> Artifacts -> WeChatAntiRecall-debug"
}
