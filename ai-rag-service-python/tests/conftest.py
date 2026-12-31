import os

import pytest

from app.infra.mysql_client import MySQLClient

# 在测试模块 import 之前保存干净的环境变量快照。
# app/main.py 顶部会执行 load_dotenv(".env", override=True)，把 .env 里的真实配置
# （真实 embedding/LLM 模型、Java 网关地址等）写进 os.environ，污染后续所有测试。
# 由于 conftest 不 import app.main，此处快照不受污染，可用于在单个测试前清除污染。
_ORIGINAL_ENV = dict(os.environ)


# pytest 自身在运行期写入的哨兵变量，清理时不得删除，否则 teardown 会 KeyError
_PYTEST_RUNTIME_ENV_KEYS = frozenset({"PYTEST_CURRENT_TEST"})


def _restore_original_env() -> None:
    """清除 load_dotenv(override=True) 在 import 阶段写入的环境变量污染。"""
    for key in list(os.environ.keys()):
        if key not in _ORIGINAL_ENV and key not in _PYTEST_RUNTIME_ENV_KEYS:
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


_ALL_MANAGED_ENV_KEYS = (
    list(_DISABLED_ENV_FLAGS)
    + list(_ENABLED_ENV_FLAGS.keys())
    + list(_FORCED_ENV_FLAGS.keys())
)


def _apply_test_env() -> None:
    """固定测试环境基线：禁用中间件、强制占位模型，防止测试发起外部网络请求。"""
    for key in _DISABLED_ENV_FLAGS:
        os.environ[key] = "false"
    for key, value in _ENABLED_ENV_FLAGS.items():
        os.environ[key] = value
    for key, value in _FORCED_ENV_FLAGS.items():
        os.environ[key] = value


def _prepare_collection_env() -> None:
    """在 pytest collection 前固定测试环境基线。

    测试模块在 import 阶段会间接导入 app.main，其顶部的
    load_dotenv(".env", override=True) 会覆盖 os.environ；若等到单测
    fixture 才清理，collection 期间模块级 load_settings() 读到的仍是
    .env 里的真实配置，造成依赖 import 顺序的偶发失败。
    """
    _restore_original_env()
    _apply_test_env()


def pytest_configure(config) -> None:
    _prepare_collection_env()


@pytest.fixture(autouse=True)
def isolate_infra_enable_flags() -> None:
    _prepare_collection_env()
    previous = {key: os.environ.get(key) for key in _ALL_MANAGED_ENV_KEYS}
    try:
        MySQLClient.reset_memory_state()
        yield
    finally:
        MySQLClient.reset_memory_state()
        _restore_original_env()
        for key, value in previous.items():
            if value is None:
                os.environ.pop(key, None)
            else:
                os.environ[key] = value
