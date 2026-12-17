#!/usr/bin/env bash
# ══════════════════════════════════════════════════════════════════════════════
# AI-RAG 多存储一致性备份脚本
#
# 覆盖四类存储（按恢复依赖顺序）：
#   1. MySQL      —— 任务/元数据权威源，用 mysqldump --single-transaction 热备
#   2. Qdrant     —— 向量库，用官方 snapshots API
#   3. OpenSearch —— 全文索引，用 snapshot API（需仓库路径已注册）
#   4. 对象存储    —— 原始文件，用 mc mirror 镜像到本地目录（S3 兼容）
#
# 设计原则：
#   - 每类存储独立开关（BACKUP_MYSQL/QDRANT/OPENSEARCH/S3），可单独跳过；
#   - 每步 fail-soft：单个失败记录到汇总，继续备份其它存储，最后统一返回码；
#   - 保留期清理：KEEP_DAYS 之外的备份目录自动删除；
#   - 幂等：按时间戳分目录，重复执行产生新快照，不覆盖历史。
#
# 用法：
#   cd deploy/backup && ./backup.sh
#   BACKUP_DIR=/data/rag-backup KEEP_DAYS=14 ./backup.sh
#   BACKUP_MYSQL=false ./backup.sh          # 跳过 MySQL
#
# 定时任务（crontab，每天 02:00）：
#   0 2 * * * cd /path/to/ai-rag/deploy/backup && ./backup.sh >> backup.log 2>&1
# ══════════════════════════════════════════════════════════════════════════════
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"

# 从根目录 .env 读取凭据（若存在）
if [ -f "$ROOT_DIR/.env" ]; then
  set -a
  # shellcheck disable=SC1090
  source "$ROOT_DIR/.env"
  set +a
fi

# ── 可配置项 ────────────────────────────────────────────────────────────────
BACKUP_DIR="${BACKUP_DIR:-$ROOT_DIR/backups}"
KEEP_DAYS="${KEEP_DAYS:-14}"
TS="$(date +%Y%m%d_%H%M%S)"
TARGET="$BACKUP_DIR/$TS"

BACKUP_MYSQL="${BACKUP_MYSQL:-true}"
BACKUP_QDRANT="${BACKUP_QDRANT:-true}"
BACKUP_OPENSEARCH="${BACKUP_OPENSEARCH:-true}"
BACKUP_S3="${BACKUP_S3:-true}"

# 容器名（与 docker-compose.yml 一致）
MYSQL_CONTAINER="${MYSQL_CONTAINER:-airag-mysql}"
QDRANT_CONTAINER="${QDRANT_CONTAINER:-airag-qdrant}"
OPENSEARCH_CONTAINER="${OPENSEARCH_CONTAINER:-airag-opensearch}"

MYSQL_DATABASE="${MYSQL_DATABASE:-rag_knowledge_base}"
MYSQL_ROOT_PASSWORD="${MYSQL_ROOT_PASSWORD:-changeme}"

QDRANT_URL="${QDRANT_URL:-http://localhost:6333}"
QDRANT_API_KEY="${QDRANT_API_KEY:-}"

OPENSEARCH_HOST="${OPENSEARCH_HOST:-localhost}"
OPENSEARCH_PORT="${OPENSEARCH_PORT:-9200}"
OPENSEARCH_USERNAME="${OPENSEARCH_USERNAME:-admin}"
OPENSEARCH_PASSWORD="${OPENSEARCH_PASSWORD:-admin}"
OPENSEARCH_SNAPSHOT_REPO="${OPENSEARCH_SNAPSHOT_REPO:-ai_rag_backup}"

MINIO_BUCKET="${MINIO_BUCKET:-ai-rag}"
MINIO_ENDPOINT="${MINIO_ENDPOINT:-http://localhost:9000}"
MINIO_ACCESS_KEY="${MINIO_ACCESS_KEY:-minioadmin}"
MINIO_SECRET_KEY="${MINIO_SECRET_KEY:-minioadmin}"

FAILED=0
SUMMARY=()

mkdir -p "$TARGET"
log() { echo "[$(date '+%F %T')] $*"; }
mark_ok()   { SUMMARY+=("OK   $1"); log "✓ $1"; }
mark_fail() { SUMMARY+=("FAIL $1"); log "✗ $1"; FAILED=1; }

# ── 1. MySQL ────────────────────────────────────────────────────────────────
backup_mysql() {
  [ "$BACKUP_MYSQL" = "true" ] || { log "MySQL 备份已跳过"; return; }
  log "备份 MySQL: $MYSQL_DATABASE"
  if docker exec "$MYSQL_CONTAINER" \
      mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" \
      --single-transaction --routines --triggers --events \
      --databases "$MYSQL_DATABASE" 2>/dev/null \
      | gzip > "$TARGET/mysql_${MYSQL_DATABASE}.sql.gz"; then
    mark_ok "MySQL ($(du -h "$TARGET/mysql_${MYSQL_DATABASE}.sql.gz" | cut -f1))"
  else
    mark_fail "MySQL"
    rm -f "$TARGET/mysql_${MYSQL_DATABASE}.sql.gz"
  fi
}

# ── 2. Qdrant snapshots ─────────────────────────────────────────────────────
backup_qdrant() {
  [ "$BACKUP_QDRANT" = "true" ] || { log "Qdrant 备份已跳过"; return; }
  log "备份 Qdrant snapshots"
  local api_auth=()
  [ -n "$QDRANT_API_KEY" ] && api_auth=(-H "api-key: $QDRANT_API_KEY")

  # 取所有 collection
  local collections
  collections=$(curl -sf "${api_auth[@]}" "$QDRANT_URL/collections" \
    | grep -o '"name":"[^"]*"' | cut -d'"' -f4)
  if [ -z "$collections" ]; then
    mark_fail "Qdrant (无法获取 collections)"
    return
  fi

  local all_ok=1
  while IFS= read -r cname; do
    [ -z "$cname" ] && continue
    local snap
    snap=$(curl -sf -X POST "${api_auth[@]}" \
      "$QDRANT_URL/collections/$cname/snapshots?wait=true" \
      | grep -o '"name":"[^"]*"' | head -1 | cut -d'"' -f4)
    if [ -n "$snap" ]; then
      curl -sf "${api_auth[@]}" -o "$TARGET/qdrant_${cname}_${snap}.snapshot" \
        "$QDRANT_URL/collections/$cname/snapshots/$snap" || all_ok=0
    else
      all_ok=0
    fi
  done <<< "$collections"

  if [ "$all_ok" = "1" ]; then
    mark_ok "Qdrant ($(echo "$collections" | wc -l) collections)"
  else
    mark_fail "Qdrant (部分 collection 失败)"
  fi
}

# ── 3. OpenSearch snapshots ─────────────────────────────────────────────────
backup_opensearch() {
  [ "$BACKUP_OPENSEARCH" = "true" ] || { log "OpenSearch 备份已跳过"; return; }
  log "备份 OpenSearch"
  local base="http://${OPENSEARCH_HOST}:${OPENSEARCH_PORT}"
  local auth=()
  [ -n "$OPENSEARCH_PASSWORD" ] && auth=(-u "$OPENSEARCH_USERNAME:$OPENSEARCH_PASSWORD")

  # 确保 snapshot repository 存在（path.repo 需在 opensearch.yml 配置）
  local repo_body
  repo_body=$(printf '{"type":"fs","settings":{"location":"/usr/share/opensearch/data/backups","compress":true}}')
  curl -sf -X PUT "${auth[@]}" -H 'Content-Type: application/json' \
    -d "$repo_body" "$base/_snapshot/$OPENSEARCH_SNAPSHOT_REPO" >/dev/null 2>&1 || true

  local snap_name="snap_$TS"
  if curl -sf -X PUT "${auth[@]}" \
    "$base/_snapshot/$OPENSEARCH_SNAPSHOT_REPO/$snap_name?wait_for_completion=true" \
    > "$TARGET/opensearch_snapshot_meta.json" 2>/dev/null; then
    # 快照存在容器数据卷内，记录元信息供恢复；如需落盘到宿主机需额外 docker cp
    docker cp "$OPENSEARCH_CONTAINER:/usr/share/opensearch/data/backups/$snap_name" \
      "$TARGET/opensearch_$snap_name" >/dev/null 2>&1 \
      && mark_ok "OpenSearch (snapshot + docker cp)" \
      || mark_ok "OpenSearch (snapshot 已建，数据在容器卷内)"
  else
    mark_fail "OpenSearch"
    rm -f "$TARGET/opensearch_snapshot_meta.json"
  fi
}

# ── 4. 对象存储（mc mirror）─────────────────────────────────────────────────
backup_s3() {
  [ "$BACKUP_S3" = "true" ] || { log "对象存储备份已跳过"; return; }
  log "备份对象存储 bucket: $MINIO_BUCKET"
  local alias="ragbak_$TS"
  mkdir -p "$TARGET/s3"
  if command -v mc >/dev/null 2>&1; then
    # 宿主机已安装 mc：直连端点镜像到本地目录
    mc alias set "$alias" "$MINIO_ENDPOINT" "$MINIO_ACCESS_KEY" "$MINIO_SECRET_KEY" >/dev/null 2>&1 \
      && mc mirror --overwrite "$alias/$MINIO_BUCKET" "$TARGET/s3/$MINIO_BUCKET" \
      && mark_ok "对象存储 (宿主机 mc)" \
      || mark_fail "对象存储"
  elif docker info >/dev/null 2>&1; then
    # 无宿主机 mc：用一次性 mc 容器，把目标目录挂进容器；endpoint 用容器可解析的地址
    local s3_endpoint="${S3_ENDPOINT_INTERNAL:-$MINIO_ENDPOINT}"
    docker run --rm \
      -v "$TARGET/s3:/backup" \
      --network "${COMPOSE_NETWORK:-ai-rag_airag}" \
      minio/mc:latest \
      --config-dir /tmp/mc sh -c "
        mc alias set $alias '$s3_endpoint' '$MINIO_ACCESS_KEY' '$MINIO_SECRET_KEY' >/dev/null 2>&1 &&
        mc mirror --overwrite $alias/$MINIO_BUCKET /backup/$MINIO_BUCKET
      " >/dev/null 2>&1 \
      && mark_ok "对象存储 (mc 容器)" \
      || mark_fail "对象存储 (mc 容器镜像失败，检查网络名/S3_ENDPOINT_INTERNAL)"
  else
    mark_fail "对象存储 (无可用 mc 客户端，也无 docker)"
  fi
}

# ── 清理过期备份 ────────────────────────────────────────────────────────────
cleanup_old() {
  log "清理 $KEEP_DAYS 天前的备份"
  find "$BACKUP_DIR" -maxdepth 1 -mindepth 1 -type d -mtime +"$KEEP_DAYS" -exec rm -rf {} + 2>/dev/null \
    && log "✓ 过期备份已清理" \
    || log "! 清理跳过（无过期目录或无权限）"
}

# ── 执行 ────────────────────────────────────────────────────────────────────
log "===== 开始备份 | 目标: $TARGET ====="
backup_mysql
backup_qdrant
backup_opensearch
backup_s3
cleanup_old

log "===== 备份汇总 ====="
for line in "${SUMMARY[@]}"; do log "  $line"; done
echo "$TS" > "$TARGET/.backup_complete"
log "备份完成标记: $TARGET/.backup_complete"
exit "$FAILED"
