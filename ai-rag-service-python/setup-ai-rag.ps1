# ============================================================================
# ai-rag 一键初始化脚本 (Windows PowerShell)
# ============================================================================
# 用法:
#   1. 克隆任意一个 ai-rag 子仓库:
#        git clone https://github.com/airag/ai-rag-service-java.git
#        cd ai-rag-service-java
#   2. 运行本脚本:
#        powershell -ExecutionPolicy Bypass -File setup-ai-rag.ps1
#   3. 脚本会自动拉取其余 3 个仓库，建立标准平级目录结构:
#
#      <父目录>\
#        └── ai-rag\
#            ├── ai-rag-doc\                  ← 主编辑区，改文档在这里
#            ├── ai-rag-service-java\         ← 通过 ..\ai-rag-doc\ 引用文档
#            ├── ai-rag-service-python\       ← 通过 ..\ai-rag-doc\ 引用文档
#            └── ai-rag-web\                  ← 通过 ..\ai-rag-doc\ 引用文档
#
#   已存在的仓库会自动 git pull 更新，不会重复克隆。
#
#   日常文档驱动开发流程:
#     1. cd ai-rag\ai-rag-doc          # 进平级 doc 仓库
#     2. 编辑文档 → git commit → git push
#     3. 各工程仓库通过相对路径 ..\ai-rag-doc\ 引用，始终是最新版本
#
#   CI/Docker 构建时，各仓库的 .gitlab-ci.yml 会自动
#   git clone ai-rag-doc 到平级目录。
# ============================================================================

$ErrorActionPreference = "Stop"

# ── 仓库清单 ──────────────────────────────────────────────────────────
$Repos = @(
  @{ Name = "ai-rag-doc";             Url = "https://github.com/airag/ai-rag-doc.git" },
  @{ Name = "ai-rag-service-java";    Url = "https://github.com/airag/ai-rag-service-java.git" },
  @{ Name = "ai-rag-service-python";  Url = "https://github.com/airag/ai-rag-service-python.git" },
  @{ Name = "ai-rag-web";             Url = "https://github.com/airag/ai-rag-web.git" }
)

# ── 检测当前仓库名 ────────────────────────────────────────────────────
$CurrentRepo = ""
try {
  $topLevel = git rev-parse --show-toplevel 2>$null
  if ($LASTEXITCODE -eq 0 -and $topLevel) {
    $CurrentRepo = Split-Path $topLevel -Leaf
  }
} catch { }

# ── 确定 ai-rag 目标目录 ──────────────────────────────────────────────
if ($topLevel) {
  $parentDir = Split-Path $topLevel -Parent
  if ((Split-Path $parentDir -Leaf) -eq "ai-rag") {
    $AiRagRoot = $parentDir
  } else {
    $AiRagRoot = Join-Path (Split-Path $topLevel -Parent) "ai-rag"
  }
} else {
  $AiRagRoot = Join-Path (Get-Location) "..\ai-rag"
}
$AiRagRoot = [System.IO.Path]::GetFullPath($AiRagRoot)

Write-Host "============================================" -ForegroundColor Cyan
Write-Host "  ai-rag 一键初始化" -ForegroundColor Cyan
Write-Host "============================================" -ForegroundColor Cyan
Write-Host ""
Write-Host "  目标目录: $AiRagRoot"
if ($CurrentRepo) {
  Write-Host "  当前仓库: $CurrentRepo"
}
Write-Host ""

if (-not (Test-Path $AiRagRoot)) {
  New-Item -ItemType Directory -Path $AiRagRoot -Force | Out-Null
}

# ══════════════════════════════════════════════════════════════════════
# Step 1: 若当前仓库不在 ai-rag 内，移入
# ══════════════════════════════════════════════════════════════════════
if ($topLevel -and (Split-Path $topLevel -Parent) -ne $AiRagRoot) {
  Write-Host ""
  Write-Host "  将当前仓库移入 ai-rag\ ..."
  $dest = Join-Path $AiRagRoot $CurrentRepo
  Move-Item $topLevel $dest
  Write-Host "  → $dest"
  # 更新当前目录引用
  $topLevel = $dest
  Set-Location $dest
}

# ══════════════════════════════════════════════════════════════════════
# Step 2: 拉取所有仓库到平级目录
# ══════════════════════════════════════════════════════════════════════
foreach ($repo in $Repos) {
  $target = Join-Path $AiRagRoot $repo.Name

  if (Test-Path (Join-Path $target ".git")) {
    Write-Host ("[{0,-22}] 已存在 → git pull" -f $repo.Name)
    Push-Location $target
    try {
      git pull --ff-only 2>&1 | ForEach-Object { Write-Host "    $_" }
    } catch {
      Write-Host "    ⚠️  pull 失败（可忽略）" -ForegroundColor Yellow
    }
    Pop-Location
  } else {
    Write-Host ("[{0,-22}] 克隆中..." -f $repo.Name)
    git clone $repo.Url $target 2>&1 | ForEach-Object { Write-Host "    $_" }
  }
}

# ══════════════════════════════════════════════════════════════════════
# 输出结果
# ══════════════════════════════════════════════════════════════════════
Write-Host ""
Write-Host "============================================" -ForegroundColor Cyan
Write-Host "  ✅ 完成！目录结构:" -ForegroundColor Cyan
Write-Host "============================================" -ForegroundColor Cyan
Get-ChildItem $AiRagRoot -Directory | ForEach-Object { Write-Host "  $($_.Name)" }

Write-Host ""
Write-Host "日常文档驱动开发流程:"
Write-Host "  1. cd $AiRagRoot\ai-rag-doc"
Write-Host "  2. 编辑文档 → git commit → git push"
Write-Host "  3. 各工程通过 ..\ai-rag-doc\ 引用，始终最新"
Write-Host ""
Write-Host "提示：各工程仓库的 .gitlab-ci.yml 已配置自动拉取 ai-rag-doc，"
Write-Host "      CI/Docker 构建时无需额外操作。"
