#!/usr/bin/env bash
#
# security-regression-gate.sh —— 越权回归门禁（知识中台蓝图「越权回归套件」）
#
# 用途：发布/升级/权限相关补丁前必跑的安全门禁。把分散在多个测试类里的越权回归
#       用例按类聚合执行，任何一类失败即阻断（fail-closed）。
#
# 用法:
#   ./scripts/security-regression-gate.sh
#   ./scripts/security-regression-gate.sh --module ai-rag-service
#
# 退出码:
#   0  全部越权回归通过 -> CI 继续
#   1  有越权用例失败   -> CI 阻断
#   2  参数/环境问题     -> CI 阻断（无法判定就拦，不放行）
#
# 设计要点:
#   1. 类名显式列出，不依赖 JUnit5 @Tag / surefire groups 配置——减少一处漂移点；
#      测试类上的 @Tag("security-regression") 仅作标记检索用，门禁以本清单为准。
#   2. 强制 UTF-8 编译：本机默认 GBK 会让中文 @DisplayName 触发 javac 误报。
#   3. -Dtest 精确匹配 + failIfNoSpecifiedTests=false：某个类临时不存在不误判为通过，
#      由 Maven 的缺类错误暴露（此处用类名白名单保证都在）。

set -uo pipefail

MODULE="ai-rag-service"
while [[ $# -gt 0 ]]; do
    case "$1" in
        --module) MODULE="${2:-}"; shift 2 ;;
        -h|--help)
            cat <<'EOF'
用法: security-regression-gate.sh [--module <maven模块>]
默认模块: ai-rag-service
EOF
            exit 0 ;;
        *) echo "[sec-gate] 未知参数: $1" >&2; exit 2 ;;
    esac
done

# 越权回归类白名单（ACL / 作用域 / 密级 / 委托 / MCP fail-closed / 审批越权 / 缓存权限版本）
SECURITY_TESTS='SearchItemAclFilterTest,ApplicationScopeNarrowingTest,GraphQueryUseCaseTest,PermissionCheckServiceTest,SearchPermissionFilterServiceTest,McpFailClosedTest,FaqReviewUseCaseTest,LifecycleReviewUseCaseTest,SearchUseCaseCacheTest'

echo "[sec-gate] 越权回归门禁启动 | module=$MODULE" >&2
echo "[sec-gate] 用例类: $SECURITY_TESTS" >&2

JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8" \
mvn -pl "$MODULE" -am test \
    -Dtest="$SECURITY_TESTS" \
    -Dsurefire.failIfNoSpecifiedTests=false

rc=$?
if [[ $rc -ne 0 ]]; then
    echo "[sec-gate] 越权回归未通过（mvn rc=$rc），阻断发布" >&2
    exit 1
fi
echo "[sec-gate] 越权回归全部通过，门禁放行" >&2
exit 0
