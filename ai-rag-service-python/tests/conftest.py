import os

import pytest

from app.infra.mysql_client import MySQLClient

# 在测试模块 import 之前保存干净的环境变量快照。
# app/main.py 顶部会执行 load_dotenv(".env", override=True)，把 .env 里的真实配置
# （真实 embedding/LLM 模型、Java 网关地址等）写进 os.environ，污染后续所有测试。
# 由于 conftest 不 import app.main，此处快照不受污染，可用于在单个测试前清除污染。
_ORIGINAL_ENV = dict(os.environ)


def _restore_original_env() -> None:
    """清除 load_dotenv(override=True) 在 import 阶段写入的环境变量污染。"""
    for key in list(os.environ.keys()):
        if key not in _ORIGINAL_ENV:
            os.environ.pop(key, None)
    for key, value in _ORIGINAL_ENV.items():
        if os.environ.get(key) != value:
            os.environ[key] = value


_DISABLED_ENV_FLAGS = [
    "MYSQL_ENABLED",
    "REDIS_ENABLED",
    "OBJECT_STORAGE_ENABLED",
    "QDRANT_ENABLED",
    "SEARCH_ENABLED",
]

# 测试环境无真实中间件：显式开启内存索引降级，让 ingest 链路能跑通并断言 degraded 语义。
_ENABLED_ENV_FLAGS = {
    "ALLOW_IN_MEMORY_INDEX_FALLBACK": "true",
}

# 强制占位模型，防止系统环境本身带有真实模型配置导致测试发起外部网络请求。
_FORCED_ENV_FLAGS = {
    "EMBEDDING_MODEL": "placeholder-embedding-model",
    "EMBEDDING_API_URL": "http://placeholder.invalid/embed",
    "LLM_MODEL": "placeholder-llm-model",
    "LLM_API_URL": "http://placeholder.invalid/llm",
}


@pytest.fixture(autouse=True)
def isolate_infra_enable_flags() -> None:
    _restore_original_env()
    previous = {key: os.environ.get(key) for key in _DISABLED_ENV_FLAGS}
    previous.update({key: os.environ.get(key) for key in _ENABLED_ENV_FLAGS})
    previous.update({key: os.environ.get(key) for key in _FORCED_ENV_FLAGS})
    try:
        MySQLClient.reset_memory_state()
        for key in _DISABLED_ENV_FLAGS:
            os.environ[key] = "false"
        for key, value in _ENABLED_ENV_FLAGS.items():
            os.environ[key] = value
        for key, value in _FORCED_ENV_FLAGS.items():
            os.environ[key] = value
        yield
    finally:
        MySQLClient.reset_memory_state()
        for key, value in previous.items():
            if value is None:
                os.environ.pop(key, None)
            else:
                os.environ[key] = value
