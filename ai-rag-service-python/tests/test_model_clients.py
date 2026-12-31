from __future__ import annotations

import json
from typing import Any

import httpx
import pytest

from app.infra.model_clients import EmbeddingClient, LLMClient, RerankClient


@pytest.mark.anyio
async def test_embedding_keeps_blank_positions_and_uses_kb_api_key() -> None:
    captured: dict[str, Any] = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured["headers"] = dict(request.headers)
        captured["payload"] = json.loads(request.content)
        return httpx.Response(
            200,
            json={"data": [{"embedding": [0.1, 0.2]}, {"embedding": [0.3, 0.4]}]},
        )

    client = EmbeddingClient("https://model.invalid/embed", "embedding-v1", 50, 1000, "default-key", 3)
    client._client = httpx.AsyncClient(transport=httpx.MockTransport(handler))
    try:
        embeddings = await client.embed(
            ["  first ", " ", "second"],
            {"embedding_model": "kb-embedding", "embedding_api_key": "kb-key"},
        )
    finally:
        await client.close()

    assert embeddings == [[0.1, 0.2], [0.0, 0.0], [0.3, 0.4]]
    assert client.detected_dim == 2
    assert captured["payload"] == {"model": "kb-embedding", "input": ["first", "second"]}
    assert captured["headers"]["authorization"] == "Bearer kb-key"


@pytest.mark.anyio
async def test_embedding_placeholder_configuration_raises_clear_error_without_http() -> None:
    """无页面模型配置时不得静默返回零向量，必须明确报错提示先配置模型并在知识库选择。"""
    client = EmbeddingClient("", "placeholder-embedding", 20, 1000, default_dim=4)
    try:
        with pytest.raises(ValueError, match="未配置 Embedding 模型"):
            await client.embed(["usable text", ""])
    finally:
        await client.close()


@pytest.mark.anyio
async def test_rerank_maps_provider_indexes_and_sorts_results() -> None:
    captured: dict[str, Any] = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured["payload"] = json.loads(request.content)
        captured["headers"] = dict(request.headers)
        return httpx.Response(
            200,
            json={"results": [{"index": 0, "relevance_score": 0.1}, {"index": 1, "relevance_score": 0.9}]},
        )

    client = RerankClient("https://model.invalid/rerank", "rerank-v1", 1, 1000, "default-key")
    client._client = httpx.AsyncClient(transport=httpx.MockTransport(handler))
    candidates = [{"item_id": "a", "score": 0.5, "snippet": "first"}, {"item_id": "b", "score": 0.2, "snippet": "second"}]
    try:
        result = await client.rerank("question", candidates, {"reranker_api_key": "kb-key"})
    finally:
        await client.close()

    assert result == [candidates[1]]
    assert captured["payload"] == {"model": "rerank-v1", "query": "question", "documents": ["first", "second"]}
    assert captured["headers"]["authorization"] == "Bearer kb-key"


@pytest.mark.anyio
async def test_rerank_failure_degrades_to_original_score_order() -> None:
    def handler(_: httpx.Request) -> httpx.Response:
        return httpx.Response(503, json={"error": "unavailable"})

    client = RerankClient("https://model.invalid/rerank", "rerank-v1", 2, 1000)
    client._client = httpx.AsyncClient(transport=httpx.MockTransport(handler))
    try:
        result = await client.rerank("question", [{"item_id": "a", "score": 0.2}, {"item_id": "b", "score": 0.9}])
    finally:
        await client.close()

    assert [candidate["item_id"] for candidate in result] == ["b", "a"]


@pytest.mark.anyio
async def test_llm_merges_kb_overrides_and_parses_openai_response() -> None:
    captured: dict[str, Any] = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured["payload"] = json.loads(request.content)
        captured["headers"] = dict(request.headers)
        return httpx.Response(200, json={"choices": [{"message": {"content": "answer"}}]})

    client = LLMClient("https://model.invalid/chat", "llm-v1", 1000, 128)
    client._client = httpx.AsyncClient(transport=httpx.MockTransport(handler))
    try:
        result = await client.generate(
            "question",
            {
                "llm_model": "kb-llm",
                "llm_api_url": "https://model.invalid/kb-chat",
                "llm_api_key": "kb-key",
                "llm_max_tokens": 256,
                "llm_ext_config": {"temperature": 0.2, "top_p": 0.8},
            },
        )
    finally:
        await client.close()

    assert result == {"answer": "answer", "prompt": "question"}
    assert captured["payload"] == {
        "model": "kb-llm",
        "messages": [{"role": "user", "content": "question"}],
        "max_tokens": 256,
        "temperature": 0.2,
        "top_p": 0.8,
    }
    assert captured["headers"]["authorization"] == "Bearer kb-key"


@pytest.mark.anyio
async def test_llm_placeholder_and_http_failure_have_stable_fallbacks() -> None:
    placeholder = LLMClient("", "placeholder-llm", 1000, 128)
    try:
        assert await placeholder.generate("question") == {"answer": "placeholder response", "prompt": "question"}
    finally:
        await placeholder.close()

    def handler(_: httpx.Request) -> httpx.Response:
        return httpx.Response(500, text="failure")

    client = LLMClient("https://model.invalid/chat", "llm-v1", 1000, 128)
    client._client = httpx.AsyncClient(transport=httpx.MockTransport(handler))
    try:
        assert await client.generate("question") == {"answer": "", "prompt": "question"}
    finally:
        await client.close()


@pytest.mark.anyio
async def test_llm_injects_enable_thinking_only_when_explicit() -> None:
    captured: dict[str, Any] = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured["payload"] = json.loads(request.content)
        return httpx.Response(200, json={"choices": [{"message": {"content": "answer"}}]})

    client = LLMClient("https://model.invalid/chat", "llm-v1", 1000, 128)
    client._client = httpx.AsyncClient(transport=httpx.MockTransport(handler))
    try:
        await client.generate("q", {"enable_thinking": False})
        assert captured["payload"]["enable_thinking"] is False
        await client.generate("q", {"enable_thinking": True})
        assert captured["payload"]["enable_thinking"] is True
        await client.generate("q", {})
        assert "enable_thinking" not in captured["payload"]
    finally:
        await client.close()
