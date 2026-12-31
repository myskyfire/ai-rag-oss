"""HyDE 假设文档端点单测：model_params 接线与保守降级。"""
import asyncio

from fastapi.testclient import TestClient

from app.core.config import load_settings
from app.main import app

client = TestClient(app)
SERVICE_PREFIX = f"/{load_settings().service_code}"
HYDE_URL = f"{SERVICE_PREFIX}/internal/search/hyde"


def test_hyde_returns_empty_without_model_params() -> None:
    resp = client.post(HYDE_URL, json={"query": "如何排查服务间调用超时"})
    assert resp.status_code == 200
    assert resp.json()["hypothetical_doc"] == ""


def test_hyde_generates_document_with_model_params(monkeypatch) -> None:
    """使用真实 LLMClient 构造函数，防止路由传参与客户端签名再次脱节。"""
    from app.infra.model_clients import LLMClient

    captured = {}

    async def fake_generate(self, prompt, *args, **kwargs):
        captured["prompt"] = prompt
        captured["model"] = self.model
        captured["max_tokens"] = self.max_tokens
        captured["api_key"] = self.api_key
        return {"answer": "排查服务间调用超时通常需检查依赖服务的响应时间、网络链路与超时阈值配置。"}

    async def fake_close(self):
        pass

    monkeypatch.setattr(LLMClient, "generate", fake_generate)
    monkeypatch.setattr(LLMClient, "close", fake_close)
    resp = client.post(HYDE_URL, json={
        "query": "如何排查服务间调用超时",
        "model_params": {
            "model_name": "qwen",
            "api_url": "http://llm/v1",
            "api_key": "sk-test-key",
            "max_tokens": 32,
        },
    })
    assert resp.status_code == 200
    assert "超时阈值" in resp.json()["hypothetical_doc"]
    assert "如何排查服务间调用超时" in captured["prompt"]
    assert captured["model"] == "qwen"
    assert captured["api_key"] == "sk-test-key"
    assert captured["max_tokens"] >= 256  # 200 字中文假设文档不能被默认 64 tokens 截断


def test_hyde_falls_back_to_empty_on_llm_error(monkeypatch) -> None:
    class FailingLLMClient:
        def __init__(self, **kwargs):
            pass

        async def generate(self, prompt):
            raise RuntimeError("llm down")

        async def close(self):
            pass

    monkeypatch.setattr("app.infra.model_clients.LLMClient", FailingLLMClient)
    resp = client.post(HYDE_URL, json={
        "query": "如何排查服务间调用超时",
        "model_params": {"model_name": "qwen", "api_url": "http://llm/v1"},
    })
    assert resp.status_code == 200
    assert resp.json()["hypothetical_doc"] == ""


def test_llm_client_sends_api_key_from_model_params(monkeypatch) -> None:
    """Java 下发的 model_params.api_key 需真正进入 LLM 请求头。"""
    import httpx
    from app.infra.model_clients import LLMClient

    captured = {}

    class FakeResponse:
        status_code = 200

        def json(self):
            return {"choices": [{"message": {"content": "ok"}}]}

    async def fake_post(self, url, **kwargs):
        captured["headers"] = kwargs.get("headers") or {}
        return FakeResponse()

    monkeypatch.setattr(httpx.AsyncClient, "post", fake_post)
    llm = LLMClient(api_url="http://llm/v1", model="qwen", timeout_ms=5000,
                    max_tokens=256, api_key="sk-from-kb")
    result = asyncio.run(llm.generate("hello"))
    assert result["answer"] == "ok"
    assert captured["headers"].get("Authorization") == "Bearer sk-from-kb"
