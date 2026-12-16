#!/usr/bin/env bash
#
# eval-gate.sh —— 评测门禁 CI 检查脚本（能力 6）
#
# 用法:
#   ./scripts/eval-gate.sh --base-url http://rag-api:8080 --task-id 123
#   ./scripts/eval-gate.sh --base-url ... --task-id 123 --timeout 1800 --poll 15
#
# 退出码:
#   0  门禁通过 / 仅报告 / 未配置门禁  -> CI 继续
#   1  门禁未通过（blocking=true）      -> CI 阻断
#   2  参数错误或环境问题（无法判定）    -> CI 阻断（宁可误报，不可漏报）
#
# 设计要点:
#   1. 只认 API 返回的 blocking 字段，不在脚本里重新计算阈值——
#      阈值口径的唯一来源是后端 EvalGateEvaluator，两处各算一份必然漂移。
#   2. 任务未结束时脚本自己轮询等待，而不是让 CI 猜要 sleep 多久。
#   3. 无法判定时返回非零：门禁的价值在于"不确定就拦"，放行才是危险方向。
#   4. 不依赖 jq（CI 镜像里常常没有），用 grep 提取字段。

set -uo pipefail

BASE_URL=""
TASK_ID=""
TOKEN=""
TIMEOUT=1800
POLL_INTERVAL=15

usage() {
    cat <<'EOF'
用法: eval-gate.sh --base-url <url> --task-id <id> [选项]

必填:
  --base-url <url>     RAG 服务地址，如 http://rag-api:8080
  --task-id <id>       评测任务 ID

选填:
  --token <token>      Authorization Bearer token（服务开启鉴权时需要）
  --timeout <sec>      等待评测完成的最长秒数，默认 1800
  --poll <sec>         轮询间隔秒数，默认 15
  -h, --help           显示本帮助
EOF
}

log() { echo "[eval-gate] $*" >&2; }

while [[ $# -gt 0 ]]; do
    case "$1" in
        --base-url) BASE_URL="${2:-}"; shift 2 ;;
        --task-id)  TASK_ID="${2:-}";  shift 2 ;;
        --token)    TOKEN="${2:-}";    shift 2 ;;
        --timeout)  TIMEOUT="${2:-}";  shift 2 ;;
        --poll)     POLL_INTERVAL="${2:-}"; shift 2 ;;
        -h|--help)  usage; exit 0 ;;
        *) log "未知参数: $1"; usage; exit 2 ;;
    esac
done

if [[ -z "$BASE_URL" || -z "$TASK_ID" ]]; then
    log "缺少必填参数"
    usage
    exit 2
fi

# 去掉末尾斜杠，避免拼出 //rag/...
BASE_URL="${BASE_URL%/}"
URL="${BASE_URL}/rag/eval/tasks/${TASK_ID}/gate-verdict"

auth_args=()
if [[ -n "$TOKEN" ]]; then
    auth_args=(-H "Authorization: Bearer ${TOKEN}")
fi

if ! command -v curl >/dev/null 2>&1; then
    log "环境缺少 curl，无法判定门禁"
    exit 2
fi

# 从 JSON 里取一个字符串/null 字段值。不引 jq 是为了兼容精简 CI 镜像。
json_field() {
    local body="$1" key="$2"
    printf '%s' "$body" \
        | grep -o "\"${key}\"[[:space:]]*:[[:space:]]*\(\"[^\"]*\"\|true\|false\|null\)" \
        | head -n 1 \
        | sed -e 's/^[^:]*:[[:space:]]*//' -e 's/^"//' -e 's/"$//'
}

deadline=$(( $(date +%s) + TIMEOUT ))
attempt=0

while :; do
    attempt=$(( attempt + 1 ))
    body="$(curl -sS --max-time 30 "${auth_args[@]}" "$URL" 2>&1)"
    curl_rc=$?

    if [[ $curl_rc -ne 0 ]]; then
        log "第 ${attempt} 次请求失败 (curl rc=${curl_rc}): ${body}"
        if [[ $(date +%s) -ge $deadline ]]; then
            log "已超时，无法获取门禁结果 -> 阻断"
            exit 2
        fi
        sleep "$POLL_INTERVAL"
        continue
    fi

    task_status="$(json_field "$body" "taskStatus")"
    gate_status="$(json_field "$body" "gateStatus")"
    blocking="$(json_field "$body" "blocking")"
    provenance="$(json_field "$body" "provenanceChecksum")"

    # 请求成功但结构不对：多半是鉴权失败或路径错误，不能当成通过
    if [[ -z "$blocking" ]]; then
        log "响应缺少 blocking 字段，无法判定。响应体: ${body}"
        exit 2
    fi

    log "taskStatus=${task_status:-?} gateStatus=${gate_status:-?} blocking=${blocking}"

    if [[ "$blocking" == "true" ]]; then
        log "=================================================="
        log "门禁未通过，阻断发布"
        log "评测任务: ${TASK_ID}"
        log "任务状态: ${task_status}"
        log "门禁结论: ${gate_status}"
        log "代码溯源: ${provenance:-<未记录>}"
        log "违例明细见 gateReport 字段（接口返回体）"
        log "=================================================="
        exit 1
    fi

    if [[ "$task_status" == "completed" || "$task_status" == "failed" ]]; then
        # 已结束且不阻断：pass / report_only / none 都放行
        log "门禁未阻断，CI 继续（gateStatus=${gate_status:-none}）"
        exit 0
    fi

    if [[ $(date +%s) -ge $deadline ]]; then
        log "等待超时（${TIMEOUT}s），评测仍未结束（taskStatus=${task_status:-?}）-> 阻断"
        exit 2
    fi

    sleep "$POLL_INTERVAL"
done
