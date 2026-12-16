#!/usr/bin/env bash
# =============================================================================
# G6 可观测开启验证闭环（可选交付，对标 WeKnora 文档化验证路径）
#
# 用途：打开可观测开关后，打一次「检索 + 问答」，断言：
#   1) 服务正常响应（HTTP 2xx）；
#   2) 响应头回传 X-Trace-Id（trace 链路生效）；
#   3) 打印 Langfuse / 统一视图的人工核对清单。
#
# 只读：脚本只发查询请求，不写任何生产数据；不依赖 jq / python，仅用 curl + grep。
# 用法：bash deploy/observability/observability-selfcheck.sh [BASE_URL] [KB_ID]
#   例：bash deploy/observability/observability-selfcheck.sh http://localhost:80 1
# =============================================================================
set -uo pipefail

BASE_URL="${1:-http://localhost:80}"
KB_ID="${2:-1}"
CONTEXT="${CONTEXT_PATH:-}"  # 若 application name 作为 context-path，按需填，如 /ai-rag-service
ROOT="${BASE_URL}${CONTEXT}"

fail=0
check() {
  local label="$1" ok="$2"
  if [ "$ok" = "1" ]; then
    echo "[PASS] $label"
  else
    echo "[FAIL] $label"
    fail=1
  fi
}

echo "== G6 可观测自检 =="
echo "目标: $ROOT"

# 1) 健康检查（若端点存在）
health_code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 "$ROOT/rag/health" || echo "000")
if [ "$health_code" = "000" ]; then
  echo "[SKIP] 健康检查端点不可用（不影响后续检查）"
fi

# 2) 检索接口：取响应头 X-Trace-Id
trace_id="ai-rag-selfcheck-$(date +%s)"
tmp_headers=$(mktemp)
http_code=$(curl -s -D "$tmp_headers" -o /dev/null --max-time 20 \
  -H 'Content-Type: application/json' \
  -H "X-Trace-Id: $trace_id" \
  -H "X-Langfuse-Metadata: {\"team\":\"selfcheck\",\"env\":\"verify\"}" \
  -X POST "$ROOT/rag/search" \
  -d "{\"query\":\"检索增强的工作原理是什么\",\"knowledgeBaseIds\":[$KB_ID],\"limit\":5}" \
  -w '%{http_code}' || echo "000")

echo "检索响应码: $http_code | 期望 traceId: $trace_id"
check "检索接口返回 2xx" "$([ "$http_code" -ge 200 ] && [ "$http_code" -lt 300 ] && echo 1 || echo 0)"

if grep -qi '^x-trace-id:' "$tmp_headers"; then
  check "响应头回传 X-Trace-Id" 1
  echo "  -> $(grep -i '^x-trace-id:' "$tmp_headers" | tr -d '\r')"
else
  check "响应头回传 X-Trace-Id" 0
fi
rm -f "$tmp_headers"

# 3) 问答接口（走 LLM，验证 gen_ai.chat span）
ask_code=$(curl -s -o /dev/null --max-time 60 -w '%{http_code}' \
  -H 'Content-Type: application/json' \
  -H "X-Trace-Id: $trace_id" \
  -X POST "$ROOT/rag/ask" \
  -d "{\"query\":\"请简述向量检索与BM25的区别\",\"kbIds\":[$KB_ID],\"topK\":5}" \
  || echo "000")
check "问答接口返回 2xx" "$([ "$ask_code" -ge 200 ] && [ "$ask_code" -lt 300 ] && echo 1 || echo 0)"

# 4) 人工核对清单（脚本无法自动读 Langfuse，打印指引）
echo
echo "== 人工核对清单（在 Langfuse / 统一视图确认） =="
echo " traceId: $trace_id"
echo " - Langfuse 中应出现同一 traceId 的 trace，包含以下 span："
echo "     rag.retrieval        （检索诊断开启时带 rag.diag.* 属性）"
echo "     gen_ai.chat          （问答，带 usage / call_purpose）"
echo "     gen_ai.chat 的 rag.meta.team=selfcheck（G8 业务元数据）"
echo " - 统一视图（管理员）：GET $ROOT/rag/ops/observability/by-trace?traceId=$trace_id"
echo "     应聚合出 queryLogs / audits / diagnostics 及 langfuseUrl"
echo " - 同一 query 连打两次，第二次 gen_ai.chat 应带 rag.cache.status（开启缓存遥测时）"

echo
if [ "$fail" = "0" ]; then
  echo "自检 HTTP 断言全部通过；请按上面清单在 Langfuse 完成 span 核对。"
else
  echo "自检存在失败项，请检查服务是否启动、开关是否打开、context-path 是否正确。"
fi
exit "$fail"
