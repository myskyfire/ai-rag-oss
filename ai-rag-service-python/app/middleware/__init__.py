import logging
import time

from starlette.middleware.base import BaseHTTPMiddleware
from starlette.requests import Request
from starlette.responses import Response

from app.core.trace_context import set_trace_id

logger = logging.getLogger(__name__)

# 不需要记录 body 的路径前缀（健康检查等）
_SKIP_BODY_PATHS = frozenset({"/health"})


class TraceIdMiddleware(BaseHTTPMiddleware):
    """从 HTTP 请求中提取 X-Trace-Id，注入到日志上下文中。

    优先级：X-Trace-Id 头 > JSON Body trace_id > uvicorn request_id。
    通过 ContextVar 写入，TraceIdFilter 自动注入每条日志。
    """

    async def dispatch(self, request: Request, call_next) -> Response:
        trace_id = (
            request.headers.get("X-Trace-Id")
            or request.headers.get("x-trace-id")
        )
        # Java→Python 走 payload.trace_id 传链路 ID（见 PythonServiceGateway.buildBasePayload）。
        # request.body() 会被 Starlette 缓存，下游 request.json() 仍可读，不破坏原有路由。
        if not trace_id and request.headers.get("content-type", "").startswith("application/json"):
            try:
                body = await request.body()
                if body:
                    import json
                    payload = json.loads(body)
                    if isinstance(payload, dict):
                        trace_id = payload.get("trace_id") or payload.get("traceId")
            except Exception:  # noqa: BLE001 - trace 提取失败不能影响请求处理
                pass
        if not trace_id:
            # fallback: 使用 uvicorn 自动生成的 request id
            trace_id = getattr(request.state, "request_id", None) or "no-trace-id"
        # 注入到 ContextVar（所有日志自动生效、可观测 span 复用）和 request.state（路由层兼容）
        set_trace_id(trace_id)
        request.state.trace_id = trace_id
        response = await call_next(request)
        return response


class RequestLoggingMiddleware(BaseHTTPMiddleware):
    """记录所有 HTTP 请求的路径、耗时、状态码。"""

    async def dispatch(self, request: Request, call_next) -> Response:
        start = time.perf_counter()
        response = await call_next(request)
        elapsed_ms = round((time.perf_counter() - start) * 1000, 2)

        path = request.url.path
        if any(path.startswith(p) for p in _SKIP_BODY_PATHS):
            logger.debug("Request completed")
        elif response.status_code >= 500:
            logger.error("Request completed with server error")
        elif response.status_code >= 400:
            logger.warning("Request completed with client error")
        else:
            logger.info("Request completed")

        return response
