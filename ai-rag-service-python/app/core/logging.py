import logging
import os
import sys

from pythonjsonlogger import jsonlogger

from app.core.trace_context import TraceIdFilter


def setup_logging():
    """配置日志：JSON 格式，仅输出到标准输出。

    规范要求：
    - 禁止使用 FileHandler / RotatingFileHandler。
    - 日志必须输出到 stdout，便于 Kubernetes 日志采集。
    - 日志级别通过环境变量 LOG_LEVEL 控制，默认 INFO。
    - 通过 TraceIdFilter 自动注入 trace_id 到每条日志。
    """
    log_level = getattr(logging, os.getenv("LOG_LEVEL", "INFO").upper(), logging.INFO)

    # JSON 格式化器
    formatter = jsonlogger.JsonFormatter(
        fmt="%(asctime)s %(name)s %(levelname)s %(trace_id)s %(message)s",
        rename_fields={
            "asctime": "timestamp",
            "name": "logger",
            "levelname": "level",
        },
        json_ensure_ascii=False,
    )

    # 标准输出 Handler（唯一允许的 Handler）
    handler = logging.StreamHandler(sys.stdout)
    handler.setFormatter(formatter)

    # 注册 TraceIdFilter，自动注入 trace_id 到每条日志
    root_logger = logging.getLogger()
    root_logger.handlers.clear()
    root_logger.addHandler(handler)
    root_logger.addFilter(TraceIdFilter())
    root_logger.setLevel(log_level)

    # 降低第三方库日志级别
    logging.getLogger("uvicorn").setLevel(logging.WARNING)
    logging.getLogger("uvicorn.access").setLevel(logging.WARNING)

