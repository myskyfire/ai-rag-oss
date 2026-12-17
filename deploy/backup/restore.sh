#!/usr/bin/env bash
# ══════════════════════════════════════════════════════════════════════════════
# AI-RAG 多存储恢复脚本（危险操作，务必先读说明）
#
# ⚠️ 本脚本会【覆盖】当前 MySQL 数据库与对象存储，执行前必须有明确的恢复目标。
#
# 恢复顺序（与备份依赖一致）：
#   1. MySQL      —— 先恢复权威源（任务/元数据）
#   2. 对象存储    —— 恢复原始文件
#   3. Qdrant     —— 恢复向量
#   4. OpenSearch —— 恢复全文索引
#   恢复完成后建议触发全量重建对账（见 system reindex-all 接口）确保三方一致。
#
# 用法：
#   ./restore.sh <备份时间戳目录名>        # 如 ./restore.sh 20261217_020000
#   ./restore.sh <目录名> --mysql-only     # 只恢复 MySQL（最常用，用于误删回滚）
#   ./restore.sh --list                    # 列出可用备份
#
# 安全设计：
#   - 默认逐项二次确认（输入 yes 才执行），--yes 可跳过（CI/紧急场景）；
#   - 每项独立开关，避免"只想恢复 MySQL 却把向量库也冲了"；
#   - 恢复 MySQL 前自动再 dump 一份当前库到 .pre-restore 做兜底。
# ══════════════════════════════════════════════════════════════════════════════
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"

if [ -f "$ROOT_DIR/.env" ]; then
  set -a
  # shellcheck disable=SC1090
  source "$ROOT_DIR/.env"
  set +a
fi

BACKUP_DIR="${BACKUP_DIR:-$ROOT_DIR/backups}"

if [ "${1:-}" = "--list" ]; then
  echo "可用备份（$BACKUP_DIR）:"
  ls -1dt "$BACKUP_DIR"/*/ 2>/dev/null | head -30 || echo "  (无)"
  exit 0
fi

TARGET_NAME="${1:-}"
[ -z "$TARGET_NAME" ] && { echo "用法: ./restore.sh <备份目录名> [--mysql-only] [--yes]"; exit 1; }
TARGET="$BACKUP_DIR/$TARGET_NAME"
[ ! -d "$TARGET" ] && { echo "备份目录不存在: $TARGET"; exit 1; }

MYSQL_ONLY=false
ASSUME_YES=false
for arg in "${@:2}"; do
  case "$arg" in
    --mysql-only) MYSQL_ONLY=true ;;
    --yes) ASSUME_YES=true ;;
  esac
done

MYSQL_CONTAINER="${MYSQL_CONTAINER:-airag-mysql}"
QDRANT_CONTAINER="${QDRANT_CONTAINER:-airag-qdrant}"
MYSQL_DATABASE="${MYSQL_DATABASE:-rag_knowledge_base}"
MYSQL_ROOT_PASSWORD="${MYSQL_ROOT_PASSWORD:-changeme}"
QDRANT_URL="${QDRANT_URL:-http://localhost:6333}"
QDRANT_API_KEY="${QDRANT_API_KEY:-}"

confirm() {
  [ "$ASSUME_YES" = "true" ] && return 0
  read -r -p "⚠️ $1 输入 yes 确认: " ans
  [ "$ans" = "yes" ]
}

log() { echo "[$(date '+%F %T')] $*"; }

# ── 1. MySQL ────────────────────────────────────────────────────────────────
MYSQL_DUMP="$TARGET/mysql_${MYSQL_DATABASE}.sql.gz"
if [ -f "$MYSQL_DUMP" ]; then
  if confirm "即将覆盖数据库 $MYSQL_DATABASE，先自动备份当前库到 .pre-restore。继续？"; then
    log "恢复前兜底：dump 当前库"
    docker exec "$MYSQL_CONTAINER" \
      mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --single-transaction --databases "$MYSQL_DATABASE" 2>/dev/null \
      | gzip > "$TARGET/mysql_${MYSQL_DATABASE}.pre-restore.sql.gz"

    log "恢复 MySQL: $MYSQL_DUMP"
    gunzip -c "$MYSQL_DUMP" | docker exec -i "$MYSQL_CONTAINER" \
      mysql -uroot -p"$MYSQL_ROOT_PASSWORD" 2>/dev/null \
      && log "✓ MySQL 已恢复" \
      || log "✗ MySQL 恢复失败"
  fi
else
  log "! 未找到 MySQL 备份: $MYSQL_DUMP（跳过）"
fi

if [ "$MYSQL_ONLY" = "true" ]; then
  log "仅恢复 MySQL 模式，结束"
  exit 0
fi

# ── 2. 对象存储 ─────────────────────────────────────────────────────────────
S3_DIR="$TARGET/s3"
if [ -d "$S3_DIR" ] && [ -n "$(ls -A "$S3_DIR" 2>/dev/null)" ]; then
  if confirm "即将用备份覆盖对象存储文件。继续？"; then
    log "对象存储恢复需手动执行（避免误覆盖）："
    log "  mc mirror --overwrite <local-dir> <alias>/<bucket>"
    log "  源目录: $S3_DIR"
  fi
fi

# ── 3. Qdrant ───────────────────────────────────────────────────────────────
QDRANT_SNAPS=$(find "$TARGET" -maxdepth 1 -name 'qdrant_*.snapshot' 2>/dev/null)
if [ -n "$QDRANT_SNAPS" ]; then
  if confirm "即将恢复 Qdrant 向量快照（会覆盖同名 collection）。继续？"; then
    api_auth=()
    [ -n "$QDRANT_API_KEY" ] && api_auth=(-H "api-key: $QDRANT_API_KEY")
    while IFS= read -r snapfile; do
      [ -z "$snapfile" ] && continue
      fname=$(basename "$snapfile")
      cname=$(echo "$fname" | sed -E 's/^qdrant_(.*)_[0-9a-f]{8}\.snapshot$/\1/')
      log "恢复 Qdrant collection: $cname"
      curl -sf -X POST "${api_auth[@]}" -H 'Content-Type: application/octet-stream' \
        --data-binary @"$snapfile" \
        "$QDRANT_URL/collections/$cname/snapshots/upload?wait=true" \
        && log "✓ $cname" \
        || log "✗ $cname"
    done <<< "$QDRANT_SNAPS"
  fi
fi

# ── 4. OpenSearch ───────────────────────────────────────────────────────────
log "OpenSearch 恢复：快照数据在容器卷内，需在容器内执行 _restore："
log "  POST /_snapshot/<repo>/<snap>/_restore  { \"indices\": \"*\", \"rename_pattern\": ..., }"

log "===== 恢复流程结束，建议随后触发全量重建对账 ====="
