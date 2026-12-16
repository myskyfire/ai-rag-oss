"""
全链路 trace_id 上下文管理。

使用 contextvars.ContextVar 存储 trace_id，配合 TraceIdFilter 自动
注入到每条日志的 record 中，无需在每个 logger 调用处手动传 extra=。

用法：
    from app.core.trace_context import trace_id_var, set_trace_id

    set_trace_id("abc-123")
    logger.info("这条日志自动带 trace_id")  # 不用手动传 extra=
"""

import logging
from contextvars import ContextVar

# 默认值 "no-trace-id" — 在 TraceIdMiddleware 设置之前会显示此值
trace_id_var: ContextVar[str] = ContextVar("trace_id", default="no-trace-id")


def set_trace_id(trace_id: str) -> None:
    """设置当前协程的 trace_id。"""
    trace_id_var.set(trace_id)


def get_trace_id() -> str:
    """获取当前协程的 trace_id。"""
    return trace_id_var.get()


class TraceIdFilter(logging.Filter):
    """自动将 trace_id 注入到每条日志记录的 LogRecord 中。

    在 setup_logging() 中注册到 root logger，对所有 handler 生效。
    后续只需 logger.info("...")，不必手动传 extra={"trace_id": ...}。
    """

    def filter(self, record: logging.LogRecord) -> bool:
        # 如果调用方手动传了 extra={"trace_id": ...}，保留调用方的值；否则注入 context 中的值
        if not getattr(record, "trace_id", None):
            record.trace_id = trace_id_var.get()
        return True
