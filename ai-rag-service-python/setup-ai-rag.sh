#!/usr/bin/env bash
# ============================================================================
# ai-rag 一键初始化脚本
# ============================================================================
# 用法:
#   1. 克隆任意一个 ai-rag 子仓库:
#        git clone https://github.com/airag/ai-rag-service-java.git
#        cd ai-rag-service-java
#   2. 运行本脚本:
#        bash setup-ai-rag.sh
#   3. 脚本会自动拉取其余 3 个仓库，建立标准平级目录结构:
#
#      <父目录>/
#        └── ai-rag/
#            ├── ai-rag-doc/                  ← 主编辑区，改文档在这里
#            ├── ai-rag-service-java/         ← 通过 ../ai-rag-doc/ 引用文档
#            ├── ai-rag-service-python/       ← 通过 ../ai-rag-doc/ 引用文档
#            └── ai-rag-web/                  ← 通过 ../ai-rag-doc/ 引用文档
#
#   已存在的仓库会自动 git pull 更新，不会重复克隆。
#
#   日常文档驱动开发流程:
#     1. cd ai-rag/ai-rag-doc          # 进平级 doc 仓库
#     2. 编辑文档 → git commit → git push
#     3. 各工程仓库通过相对路径 ../ai-rag-doc/ 引用，始终是最新版本
#
#   CI/Docker 构建时，各仓库的 .gitlab-ci.yml 会自动
#   git clone ai-rag-doc 到平级目录。
# ============================================================================

set -euo pipefail

# ── 仓库清单 ──────────────────────────────────────────────────────────
declare -A ALL_REPOS=(
  ["ai-rag-doc"]="https://github.com/airag/ai-rag-doc.git"
  ["ai-rag-service-java"]="https://github.com/airag/ai-rag-service-java.git"
  ["ai-rag-service-python"]="https://github.com/airag/ai-rag-service-python.git"
  ["ai-rag-web"]="https://github.com/airag/ai-rag-web.git"
)

# ── 检测当前仓库名 ────────────────────────────────────────────────────
CURRENT_TOPDIR=$(git rev-parse --show-toplevel 2>/dev/null || echo "")
CURRENT_REPO=""
if [ -n "$CURRENT_TOPDIR" ]; then
  CURRENT_REPO=$(basename "$CURRENT_TOPDIR")
fi

# ── 确定 ai-rag 目标目录 ──────────────────────────────────────────────
if [ -n "$CURRENT_TOPDIR" ] && [ "$(basename "$(dirname "$CURRENT_TOPDIR")")" = "ai-rag" ]; then
  AI_RAG_ROOT=$(dirname "$CURRENT_TOPDIR")
else
  AI_RAG_ROOT="$(pwd)/../ai-rag"
  AI_RAG_ROOT=$(cd "$AI_RAG_ROOT" 2>/dev/null && pwd || echo "$AI_RAG_ROOT")
fi

echo "============================================"
echo "  ai-rag 一键初始化"
echo "============================================"
echo ""
echo "  目标目录: ${AI_RAG_ROOT}"
if [ -n "$CURRENT_REPO" ]; then
  echo "  当前仓库: ${CURRENT_REPO}"
fi
echo ""

mkdir -p "${AI_RAG_ROOT}"

# ══════════════════════════════════════════════════════════════════════
# Step 1: 拉取所有仓库到平级目录
# ══════════════════════════════════════════════════════════════════════
echo "── 拉取所有仓库到平级目录 ──"
for NAME in "${!ALL_REPOS[@]}"; do
  URL="${ALL_REPOS[$NAME]}"
  TARGET="${AI_RAG_ROOT}/${NAME}"

  if [ -d "${TARGET}/.git" ]; then
    echo "[$(printf '%-22s' "$NAME")] 已存在 → git pull"
    (cd "${TARGET}" && git pull --ff-only 2>&1 | sed 's/^/    /') || echo "    ⚠️  pull 失败（可忽略）"
  else
    echo "[$(printf '%-22s' "$NAME")] 克隆中..."
    git clone "${URL}" "${TARGET}" 2>&1 | sed 's/^/    /'
  fi
done

# ══════════════════════════════════════════════════════════════════════
# Step 2: 若当前仓库不在 ai-rag 内，移入
# ══════════════════════════════════════════════════════════════════════
if [ -n "$CURRENT_TOPDIR" ] && [ "$(dirname "$CURRENT_TOPDIR")" != "$AI_RAG_ROOT" ]; then
  echo ""
  echo "  将当前仓库移入 ai-rag/ ..."
  mv "${CURRENT_TOPDIR}" "${AI_RAG_ROOT}/${CURRENT_REPO}"
  echo "  → ${AI_RAG_ROOT}/${CURRENT_REPO}"
fi

# ══════════════════════════════════════════════════════════════════════
# 输出结果
# ══════════════════════════════════════════════════════════════════════
echo ""
echo "============================================"
echo "  ✅ 完成！"
echo "============================================"
echo ""
echo "  目录结构:"
ls -1 "${AI_RAG_ROOT}/" | sed 's/^/    /'
echo ""
echo "  日常文档驱动开发流程:"
echo "    1. cd ${AI_RAG_ROOT}/ai-rag-doc"
echo "    2. 编辑文档 → git commit → git push"
echo "    3. 各工程通过 ../ai-rag-doc/ 引用，始终最新"
echo ""
echo "  提示：各工程仓库的 .gitlab-ci.yml 已配置自动拉取 ai-rag-doc，"
echo "        CI/Docker 构建时无需额外操作。"
