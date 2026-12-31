from fastapi.testclient import TestClient

import pytest

from app.core.config import load_settings
from app.infra.java_gateway import JavaGateway
from app.main import app

client = TestClient(app)

# 业务路由统一注册在 /{service_code} 前缀下（与平台网关转发路径一致）
SERVICE_PREFIX = f"/{load_settings().service_code}"


@pytest.fixture(autouse=True)
def stub_java_callback(monkeypatch):
    async def report_task_result(*_args, **_kwargs):
        return {"callbackDelivered": True}

    monkeypatch.setattr(JavaGateway, "report_task_result", report_task_result)


@pytest.fixture(autouse=True)
def stub_embedding_for_task_trigger(monkeypatch):
    """任务触发用例只关注路由/任务编排，不依赖真实 Embedding 服务：按 KB 维度返回零向量桩。"""
    async def fake_embed(self, texts, knowledge_base_config=None, trace_id=None):
        dim = int((knowledge_base_config or {}).get("embedding_dimension") or 8)
        return [[0.0] * dim for _ in texts]

    monkeypatch.setattr("app.infra.model_clients.EmbeddingClient.embed", fake_embed)


def test_health() -> None:
    response = client.get("/health")
    assert response.status_code == 200
    assert response.text == "OK"


def test_startupz_returns_ok() -> None:
    response = client.get("/startupz")
    assert response.status_code == 200
    assert response.text == "OK"


def test_readyz_reports_disabled_components_without_leaking_configuration(monkeypatch) -> None:
    class Component:
        enabled = False

    class Settings:
        mysql = Component()
        redis = Component()

    monkeypatch.setattr("app.api.health.load_settings", lambda: Settings())
    response = client.get("/readyz")

    assert response.status_code == 200
    assert response.json() == {
        "status": "ready",
        "components": {"mysql": "disabled", "redis": "disabled"},
    }
    assert "localhost" not in response.text
    assert "redis://" not in response.text


def test_readyz_marks_enabled_mysql_failure_unready(monkeypatch) -> None:
    class MySQL:
        enabled = True
        host = "db.internal"
        port = 3306
        username = "user"
        password = "secret"
        database = "rag"
        connect_timeout_seconds = 1

    class Redis:
        enabled = False

    class Settings:
        mysql = MySQL()
        redis = Redis()

    async def fail_connect(**_kwargs):
        raise OSError("unavailable")

    monkeypatch.setattr("app.api.health.load_settings", lambda: Settings())
    monkeypatch.setattr("aiomysql.connect", fail_connect)
    response = client.get("/readyz")

    assert response.status_code == 200
    assert response.json() == {
        "status": "unready",
        "components": {"mysql": "unready", "redis": "disabled"},
    }
    assert "db.internal" not in response.text


def test_internal_rewrite() -> None:
    response = client.post(f"{SERVICE_PREFIX}/internal/search/rewrite", json={"query": "  hello  "})
    assert response.status_code == 200
    assert response.json()["rewritten_query"] == "hello"


def test_graph_delete_by_item_returns_controlled_503_on_cleanup_error(monkeypatch) -> None:
    from app.api.internal import routes

    async def fail_cleanup(**_kwargs):
        raise RuntimeError("neo4j unavailable")

    monkeypatch.setattr(routes, "_delete_graph_nodes", fail_cleanup)

    response = client.post(
        f"{SERVICE_PREFIX}/internal/graph/delete-by-item",
        json={"item_id": "item-1", "trace_id": "trace-1"},
    )

    assert response.status_code == 503
    assert response.json() == {"detail": "graph cleanup temporarily unavailable"}


def test_graph_delete_by_chunk_ids_returns_controlled_503_on_cleanup_error(monkeypatch) -> None:
    from app.api.internal import routes

    async def fail_cleanup(**_kwargs):
        raise RuntimeError("qdrant unavailable")

    monkeypatch.setattr(routes, "_delete_graph_nodes", fail_cleanup)

    response = client.post(
        f"{SERVICE_PREFIX}/internal/graph/delete-by-chunk-ids",
        json={"chunk_ids": ["chunk-1"], "trace_id": "trace-1"},
    )

    assert response.status_code == 503
    assert response.json() == {"detail": "graph cleanup temporarily unavailable"}


def test_graph_delete_by_item_keeps_success_response(monkeypatch) -> None:
    from app.api.internal import routes

    async def successful_cleanup(**_kwargs):
        return 3, 2

    monkeypatch.setattr(routes, "_delete_graph_nodes", successful_cleanup)

    response = client.post(
        f"{SERVICE_PREFIX}/internal/graph/delete-by-item",
        json={"item_id": "item-1", "trace_id": "trace-1"},
    )

    assert response.status_code == 200
    assert response.json() == {
        "item_id": "item-1",
        "deleted_chunks": 3,
        "orphan_entities_deleted": 2,
    }


def test_internal_rerank_falls_back_when_model_unavailable() -> None:
    response = client.post(
        f"{SERVICE_PREFIX}/internal/search/rerank",
        json={
            "query": "hello",
            "effective_config_version": "placeholder-rerank-model",
            "candidates": [
                {"id": "a", "score": 0.2},
                {"id": "b", "score": 0.9},
            ],
        },
    )

    assert response.status_code == 200
    payload = response.json()
    assert payload["total"] == 2
    assert payload["candidates"][0]["id"] == "b"
    assert payload["candidates"][0]["rerank_degraded"] is True


def test_health_route_keeps_root_path_independent() -> None:
    response = client.get("/health")
    assert response.status_code == 200


def test_internal_task_trigger_poll_mode() -> None:
    from app.worker.consumer.task_consumer import TaskConsumer

    consumer = TaskConsumer()
    import anyio

    anyio.run(
        consumer._mysql_client.push_pending_task,
        {
            "task_code": "task-poll-1",
            "task_type": "parse",
            "task_status": "pending",
            "payload": {"rawText": "polled once", "parseMode": "text"},
        },
    )

    response = client.post(
        f"{SERVICE_PREFIX}/internal/tasks/trigger",
        json={
            "limit": 1,
        },
    )

    assert response.status_code == 200
    payload = response.json()
    assert payload["mode"] == "poll"
    assert payload["triggered_count"] == 1
    assert payload["results"][0]["taskCode"] == "task-poll-1"


def test_internal_task_trigger_poll_mode_empty_queue_returns_nothing() -> None:
    response = client.post(
        f"{SERVICE_PREFIX}/internal/tasks/trigger",
        json={
            "limit": 1,
        },
    )

    assert response.status_code == 200
    payload = response.json()
    assert payload["mode"] == "poll"
    assert payload["triggered_count"] == 0
    assert payload["results"] == []


def test_internal_task_trigger_single_mode() -> None:
    from app.worker.consumer.task_consumer import TaskConsumer

    consumer = TaskConsumer()
    import anyio

    anyio.run(
        consumer._mysql_client.push_pending_task,
        {
            "task_code": "task-trigger-1",
            "task_type": "parse",
            "task_status": "pending",
            "payload": {"rawText": "triggered once", "parseMode": "text"},
        },
    )

    response = client.post(
        f"{SERVICE_PREFIX}/internal/tasks/trigger",
        json={
            "task_code": "task-trigger-1",
        },
    )

    assert response.status_code == 200
    payload = response.json()
    assert payload["mode"] == "single"
    assert payload["triggered_count"] == 1
    assert payload["results"][0]["taskCode"] == "task-trigger-1"


def test_internal_task_trigger_direct_mode() -> None:
    response = client.post(
        f"{SERVICE_PREFIX}/internal/tasks/trigger",
        json={
            "direct_task": {
                "task_code": "task-direct-1",
                "task_type": "parse",
                "task_status": "pending",
                "item_id": "5001",
                "file_id": "8001",
                "payload": {
                    "rawText": "direct trigger payload",
                    "parseMode": "text",
                },
            }
        },
    )

    assert response.status_code == 200
    payload = response.json()
    assert payload["mode"] == "direct"
    assert payload["triggered_count"] == 1
    assert payload["results"][0]["taskCode"] == "task-direct-1"


# 模拟 Java 从 kb_model 解析后下发的 LLM 模型配置
_TEST_MODEL_PARAMS = {
    "model_name": "test-llm",
    "api_url": "http://test-llm/v1/chat/completions",
    "api_key": "test-key",
}


def _make_fake_llm(answer: str):
    """构造一个返回固定答案的 LLMClient 替身，供路由/多跳解析单测使用。"""

    class FakeLLMClient:
        def __init__(self, **kwargs):
            pass

        async def generate(self, prompt: str) -> dict:
            return {"answer": answer}

        async def close(self) -> None:
            pass

    return FakeLLMClient


@pytest.mark.parametrize(
    "answer,expected",
    [
        ("direct", "direct"),
        ("rag — not direct", "rag"),  # 反例：含 direct 子串但首词是 rag
        ("**rag**", "rag"),
        ("DIRECT.", "direct"),
        ("not direct", "rag"),  # 未知答案安全回退 rag
    ],
)
def test_internal_route_strict_parse(monkeypatch, answer: str, expected: str) -> None:
    # LLM 配置由调用方经 model_params 注入（页面模型管理 → Java 下发）
    monkeypatch.setattr("app.infra.model_clients.LLMClient", _make_fake_llm(answer))

    response = client.post(
        f"{SERVICE_PREFIX}/internal/search/route",
        json={"query": "hi", "model_params": _TEST_MODEL_PARAMS},
    )

    assert response.status_code == 200
    assert response.json()["route"] == expected
    # binary 模式兼容：不返回 intent 字段
    assert response.json().get("intent") is None


# ── 统一意图路由（§12）：三分类 chat/kb/web ──

@pytest.mark.parametrize(
    "answer,expected_intent,expected_route",
    [
        ("chat", "chat", "direct"),
        ("kb", "kb", "rag"),
        ("web", "web", "rag"),
        ("**WEB**", "web", "rag"),          # Markdown 包装
        ("kb — not web", "kb", "rag"),       # 首词严格白名单
        ("web, because it is live", "web", "rag"),
        ("maybe", "kb", "rag"),             # 未知答案保守回 kb
        ("hello there", "kb", "rag"),       # 非白名单词保守回 kb
    ],
)
def test_internal_route_intent_strict_parse(
    monkeypatch, answer: str, expected_intent: str, expected_route: str
) -> None:
    monkeypatch.setattr("app.infra.model_clients.LLMClient", _make_fake_llm(answer))

    response = client.post(
        f"{SERVICE_PREFIX}/internal/search/route",
        json={"query": "今天天气怎么样", "mode": "intent", "model_params": _TEST_MODEL_PARAMS},
    )

    assert response.status_code == 200
    assert response.json()["intent"] == expected_intent
    assert response.json()["route"] == expected_route


def test_internal_route_explicit_intent_skips_llm(monkeypatch) -> None:
    """显式指定 intent 时跳过 LLM：即便 LLM 返回相反答案也以显式值为准。"""
    monkeypatch.setattr("app.infra.model_clients.LLMClient", _make_fake_llm("web"))

    response = client.post(
        f"{SERVICE_PREFIX}/internal/search/route",
        json={"query": "我们公司的报销标准", "mode": "intent", "intent": "kb", "model_params": _TEST_MODEL_PARAMS},
    )

    assert response.status_code == 200
    assert response.json()["intent"] == "kb"
    assert response.json()["route"] == "rag"
    assert response.json()["reason"] == "explicit"


def test_internal_route_intent_llm_unavailable_falls_back_kb(monkeypatch) -> None:
    """LLM 未配置（调用方未传 model_params）时，三分类保守回 kb，不产生空结果也不误入联网档。"""
    response = client.post(
        f"{SERVICE_PREFIX}/internal/search/route",
        json={"query": "今天天气怎么样", "mode": "intent"},
    )

    assert response.status_code == 200
    assert response.json()["intent"] == "kb"
    assert response.json()["route"] == "rag"
    assert response.json()["reason"] == "llm_unavailable"


@pytest.mark.parametrize(
    "answer,expected",
    [
        ("yes", True),
        ("no, not yes", False),  # 反例：含 yes 子串但首词是 no
        ("**yes**", True),
        ("NO", False),
        ("maybe", False),  # 未知答案安全回退 False
    ],
)
def test_internal_multihop_strict_parse(monkeypatch, answer: str, expected: bool) -> None:
    monkeypatch.setattr("app.infra.model_clients.LLMClient", _make_fake_llm(answer))

    response = client.post(
        f"{SERVICE_PREFIX}/internal/search/multihop",
        json={"query": "hi", "model_params": _TEST_MODEL_PARAMS},
    )

    assert response.status_code == 200
    assert response.json()["is_multihop"] is expected
