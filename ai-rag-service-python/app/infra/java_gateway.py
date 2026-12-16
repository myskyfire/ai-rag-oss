"""
Java 服务 HTTP 网关（Python 侧回调 Java 内部接口）。

设计依据：
- RAG内部接口协议（Java↔Python）.md — 内部接口协议
- RAG双语言部署与交互调用链设计文档.md — Java↔Python 调用链
"""

import hashlib
import logging
import time
import uuid

import httpx

from app.core.config import load_settings
from app.core.trace_context import get_trace_id


logger = logging.getLogger(__name__)


def _json_safe(value, _depth: int = 0):
    """递归把回调 detail 转成 JSON 可序列化结构。

    解析结果(parsedDocument/cleanedDocument/chunks)里可能混入图片原始字节(bytes)、
    set、非 str 键等，直接 json.dumps 会抛 "Object of type bytes is not JSON serializable"，
    导致回调三次重试耗尽、任务卡在 processing。这里统一降级：
    - bytes → 长度占位串（不传原始字节，避免超大 payload）
    - dict：键转字符串，值递归
    - list/tuple：逐项递归
    - set：转 list
    - 其它不可序列化对象 → str()
    """
    if _depth > 20:  # 防止异常深结构导致递归过深
        return str(value)
    if isinstance(value, bytes):
        return f"<bytes:{len(value)}>"
    if isinstance(value, (str, int, float, bool)) or value is None:
        return value
    if isinstance(value, dict):
        return {str(k): _json_safe(v, _depth + 1) for k, v in value.items()}
    if isinstance(value, (list, tuple)):
        return [_json_safe(v, _depth + 1) for v in value]
    if isinstance(value, set):
        return [_json_safe(v, _depth + 1) for v in value]
    return str(value)


def _build_gw_auth_token(sys_id: str, access_key_secret: str) -> str:
    """生成服务间网关鉴权 token，算法与前端 rj-server-auth-token 一致。

    格式: ${sysId}|${timestamp}|${MD5(sysId + timestamp + accessKeySecret).toUpperCase()}
    """
    timestamp = str(int(time.time() * 1000))
    raw = f"{sys_id}{timestamp}{access_key_secret}"
    md5_hex = hashlib.md5(raw.encode("utf-8")).hexdigest().upper()
    return f"{sys_id}|{timestamp}|{md5_hex}"


class JavaGateway:

    def __init__(self, transport: httpx.AsyncBaseTransport | None = None) -> None:
        settings = load_settings()
        self._base_url = settings.java_gateway.base_url.rstrip("/")
        self._callback_path = "/" + settings.java_gateway.callback_path.strip("/")
        self._stage_path = "/" + settings.java_gateway.stage_path.strip("/")
        self._timeout_ms = settings.java_gateway.timeout_ms
        self._max_retries = max(settings.java_gateway.max_retries, 1)
        self._gw_sys_id = settings.java_gateway.gw_sys_id
        self._gw_access_key_secret = settings.java_gateway.gw_access_key_secret
        self._transport = transport
        # 共享 httpx 连接池，复用 TCP/TLS 连接
        self._client = httpx.AsyncClient(
            timeout=self._timeout_ms / 1000,
            transport=transport,
            limits=httpx.Limits(max_keepalive_connections=20, max_connections=100),
        )
        logger.info(
            "【Java回调】客户端初始化 | base_url=%s | callback_path=%s | timeout=%dms | max_retries=%d | gw_auth=%s",
            self._base_url, self._callback_path, self._timeout_ms, self._max_retries,
            bool(self._gw_sys_id and self._gw_access_key_secret),
        )

    async def close(self) -> None:
        """关闭共享连接池。"""
        await self._client.aclose()

    def _build_headers(self) -> dict:
        """构建通过网关所需的最小请求头。"""
        headers = {
            "Content-Type": "application/json",
            "X-Trace-Id": get_trace_id(),
        }
        if self._gw_sys_id and self._gw_access_key_secret:
            headers["sysid"] = self._gw_sys_id
            headers["sign-server-auth"] = _build_gw_auth_token(
                self._gw_sys_id, self._gw_access_key_secret
            )
        return headers

    async def report_task_result(self, task_id: str, status: str, detail: dict | None = None, trace_id: str | None = None) -> dict:
        callback_url = f"{self._base_url}{self._callback_path}"
        callback_id = uuid.uuid4().hex
        payload = {
            "callbackId": callback_id,
            "taskCode": task_id,
            "taskStatus": status,
            "detail": _json_safe(detail or {}),
            "traceId": trace_id or "",
        }
        headers = self._build_headers()
        logger.info(
            "【Java回调】上报任务结果 | trace_id=%s | task_code=%s | status=%s | url=%s",
            trace_id, task_id, status, callback_url,
        )

        last_error: str | None = None
        for attempt in range(1, self._max_retries + 1):
            try:
                response = await self._client.post(
                    callback_url,
                    json=payload,
                    headers=headers,
                )
                response.raise_for_status()
                response_payload = response.json() if response.content else {}
                logger.info(
                    "【Java回调】上报成功 | task_code=%s | status=%s | 第%d次尝试",
                    task_id, status, attempt,
                )
                return {
                    "taskCode": task_id,
                    "taskStatus": status,
                    "detail": payload["detail"],
                    "callbackId": callback_id,
                    "callbackUrl": callback_url,
                    "callbackDelivered": True,
                    "callbackResponse": response_payload,
                }
            except Exception as exc:
                last_error = str(exc)[:200]
                logger.warning(
                    "【Java回调】上报失败 | task_code=%s | status=%s | 第%d/%d次 | 错误=%s",
                    task_id, status, attempt, self._max_retries, last_error,
                )
                if isinstance(exc, httpx.HTTPStatusError) and 400 <= exc.response.status_code < 500:
                    logger.error(
                        "【Java回调】协议/鉴权错误，不再重试 | task_code=%s | status_code=%d",
                        task_id, exc.response.status_code,
                    )
                    break

        logger.error(
            "【Java回调】重试耗尽，回传失败 | task_code=%s | status=%s",
            task_id, status,
        )
        return {
            "taskCode": task_id,
            "taskStatus": status,
            "detail": payload["detail"],
            "callbackId": callback_id,
            "callbackUrl": callback_url,
            "callbackDelivered": False,
            "callbackError": last_error,
        }

    async def report_stage(
        self,
        task_code: str,
        stage: str,
        stage_status: str,
        progress: int = 0,
        metrics: dict | None = None,
        error_code: str | None = None,
        error_message: str | None = None,
        trace_id: str | None = None,
    ) -> bool:
        """上报文档处理的一个阶段事件（best-effort，不阻断主流程）。

        阶段事件写入 kb_task_stage 时间线，供用户查看实时进度与阶段耗时。
        上报失败只记日志：进度展示降级为任务状态硬编码，不影响文档入库本身。
        callbackId 用 uuid4 保证每次逻辑上报唯一；服务端按 (taskCode, stage) 幂等。
        """
        stage_url = f"{self._base_url}{self._stage_path}"
        callback_id = uuid.uuid4().hex
        payload = {
            "callbackId": callback_id,
            "taskCode": task_code,
            "stage": stage,
            "stageStatus": stage_status,
            "progress": max(0, min(int(progress or 0), 100)),
            "metrics": _json_safe(metrics or {}),
            "errorCode": (error_code or "")[:64],
            "errorMessage": (error_message or "")[:512],
            "traceId": trace_id or "",
        }
        headers = self._build_headers()
        for attempt in range(1, self._max_retries + 1):
            try:
                response = await self._client.post(stage_url, json=payload, headers=headers)
                response.raise_for_status()
                logger.debug(
                    "【阶段上报】成功 | task_code=%s | stage=%s | status=%s | 第%d次",
                    task_code, stage, stage_status, attempt,
                )
                return True
            except Exception as exc:  # noqa: BLE001 - best effort
                if isinstance(exc, httpx.HTTPStatusError) and 400 <= exc.response.status_code < 500:
                    logger.warning(
                        "【阶段上报】协议错误不再重试 | task_code=%s | stage=%s | code=%d",
                        task_code, stage, exc.response.status_code,
                    )
                    break
                logger.warning(
                    "【阶段上报】失败 | task_code=%s | stage=%s | 第%d/%d次 | 错误=%s",
                    task_code, stage, attempt, self._max_retries, str(exc)[:120],
                )
        return False
