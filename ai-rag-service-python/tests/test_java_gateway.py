import json

import httpx
import pytest

from app.infra.java_gateway import JavaGateway, _json_safe


@pytest.mark.anyio
async def test_java_gateway_posts_task_result(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("GW_SYS_ID", "test-sys")
    monkeypatch.setenv("GW_ACCESS_KEY_SECRET", "test-secret")
    calls: list[httpx.Request] = []

    async def handler(request: httpx.Request) -> httpx.Response:
        calls.append(request)
        assert str(request.url) == "http://localhost:8080/ai-rag-service-java/internal/rag/tasks/callback"
        body = json.loads(request.content.decode("utf-8"))
        assert body["taskCode"] == "task-100"
        assert body["taskStatus"] == "success"
        assert body["detail"] == {"vectorCount": 2}
        assert body["traceId"] == ""
        assert len(body["callbackId"]) == 32
        assert request.headers["sysid"] == "test-sys"
        token_parts = request.headers["sign-server-auth"].split("|")
        assert len(token_parts) == 3
        assert token_parts[0] == "test-sys"
        assert "x-callback-id" not in request.headers
        return httpx.Response(200, json={"accepted": True})

    gateway = JavaGateway(transport=httpx.MockTransport(handler))

    result = await gateway.report_task_result("task-100", "success", {"vectorCount": 2})

    assert len(calls) == 1
    assert result["callbackDelivered"] is True
    assert result["callbackResponse"] == {"accepted": True}


@pytest.mark.anyio
async def test_java_gateway_retries_and_degrades_when_java_unavailable(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("GW_SYS_ID", "test-sys")
    monkeypatch.setenv("GW_ACCESS_KEY_SECRET", "test-secret")
    attempts = 0

    async def handler(request: httpx.Request) -> httpx.Response:
        nonlocal attempts
        attempts += 1
        return httpx.Response(503, json={"message": "temporary unavailable"})

    gateway = JavaGateway(transport=httpx.MockTransport(handler))

    result = await gateway.report_task_result("task-101", "failed", {"error": "boom"})

    assert attempts == 3
    assert result["callbackDelivered"] is False
    assert result["callbackUrl"] == "http://localhost:8080/ai-rag-service-java/internal/rag/tasks/callback"




@pytest.mark.anyio
async def test_java_gateway_can_post_without_gateway_auth_headers(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("GW_SYS_ID", raising=False)
    monkeypatch.delenv("GW_ACCESS_KEY_SECRET", raising=False)
    calls: list[httpx.Request] = []

    async def handler(request: httpx.Request) -> httpx.Response:
        calls.append(request)
        assert "sysid" not in request.headers
        assert "sign-server-auth" not in request.headers
        assert "x-callback-id" not in request.headers
        return httpx.Response(200, json={"accepted": True})

    gateway = JavaGateway(transport=httpx.MockTransport(handler))

    result = await gateway.report_task_result("task-no-gw-auth", "success")

    assert len(calls) == 1
    assert result["callbackDelivered"] is True

@pytest.mark.anyio
async def test_java_gateway_retries_with_new_nonce_and_stable_callback_id(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("GW_SYS_ID", "test-sys")
    monkeypatch.setenv("GW_ACCESS_KEY_SECRET", "test-secret")
    requests: list[httpx.Request] = []

    async def handler(request: httpx.Request) -> httpx.Response:
        requests.append(request)
        return httpx.Response(503 if len(requests) == 1 else 200, json={"accepted": True})

    gateway = JavaGateway(transport=httpx.MockTransport(handler))
    result = await gateway.report_task_result("task-retry", "success")

    assert result["callbackDelivered"] is True
    assert len(requests) == 2
    first_body = json.loads(requests[0].content)
    second_body = json.loads(requests[1].content)
    assert first_body["callbackId"] == second_body["callbackId"]
    assert "X-Callback-Id" not in requests[0].headers
    assert requests[0].headers["sign-server-auth"].split("|")[0] == "test-sys"
    assert requests[1].headers["sign-server-auth"].split("|")[0] == "test-sys"


@pytest.mark.anyio
async def test_java_gateway_uses_gateway_auth_headers_when_configured(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("GW_SYS_ID", "notify-sys")
    monkeypatch.setenv("GW_ACCESS_KEY_SECRET", "notify-secret")
    monkeypatch.setenv("JAVA_CALLBACK_SYS_ID", "callback-sys")
    monkeypatch.setenv("JAVA_CALLBACK_ACCESS_KEY_SECRET", "callback-secret")
    calls: list[httpx.Request] = []

    async def handler(request: httpx.Request) -> httpx.Response:
        calls.append(request)
        assert request.headers["sysid"] == "notify-sys"
        token_parts = request.headers["sign-server-auth"].split("|")
        assert len(token_parts) == 3
        assert token_parts[0] == "notify-sys"
        assert "x-callback-id" not in request.headers
        return httpx.Response(200, json={"accepted": True})

    gateway = JavaGateway(transport=httpx.MockTransport(handler))

    result = await gateway.report_task_result("task-cred-split", "success")

    assert len(calls) == 1
    assert result["callbackDelivered"] is True



@pytest.mark.anyio
async def test_java_gateway_refuses_to_send_unsigned_callback(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("GW_SYS_ID", raising=False)
    monkeypatch.delenv("GW_ACCESS_KEY_SECRET", raising=False)
    monkeypatch.delenv("JAVA_CALLBACK_SYS_ID", raising=False)
    monkeypatch.delenv("JAVA_CALLBACK_ACCESS_KEY_SECRET", raising=False)
    calls: list[httpx.Request] = []

    async def handler(request: httpx.Request) -> httpx.Response:
        calls.append(request)
        return httpx.Response(200, json={"accepted": True})

    gateway = JavaGateway(transport=httpx.MockTransport(handler))

    result = await gateway.report_task_result("task-unsigned", "success")

    assert len(calls) == 1
    assert result["callbackDelivered"] is True
    assert "sysid" not in calls[0].headers
    assert "sign-server-auth" not in calls[0].headers


def test_json_safe_converts_bytes_and_is_serializable() -> None:
    """回调 detail 混入图片原始字节时必须降级为占位串，否则 json.dumps 抛异常。"""
    detail = {
        "parsedDocument": {"images": [{"data": b"\x89PNG\r\n\x1a\n" + b"x" * 32}]},
        "chunks": [{"_image_bytes": b"abc", "text": "ok"}],
        "n": 5,
        "flag": True,
        "s": {1, 2},
        "none": None,
    }
    out = _json_safe(detail)
    encoded = json.dumps(out)  # 不应抛 "Object of type bytes is not JSON serializable"
    assert "<bytes:" in encoded
    assert out["chunks"][0]["_image_bytes"] == "<bytes:3>"
    assert out["n"] == 5
    assert out["flag"] is True
    assert out["none"] is None
    assert sorted(out["s"]) == [1, 2]


@pytest.mark.anyio
async def test_java_gateway_reports_stage_to_stages_endpoint(monkeypatch: pytest.MonkeyPatch) -> None:
    """阶段时间线上报走独立 /stages 端点，字段与 Java TaskStageReportRequest 对齐。"""
    monkeypatch.setenv("GW_SYS_ID", "test-sys")
    monkeypatch.setenv("GW_ACCESS_KEY_SECRET", "test-secret")
    calls: list[httpx.Request] = []

    async def handler(request: httpx.Request) -> httpx.Response:
        calls.append(request)
        assert str(request.url) == "http://localhost:8080/ai-rag-service-java/internal/rag/tasks/stages"
        body = json.loads(request.content.decode("utf-8"))
        assert body["taskCode"] == "task-stage-1"
        assert body["stage"] == "parse"
        assert body["stageStatus"] == "success"
        assert body["progress"] == 100
        assert body["metrics"] == {"characters": 1234}
        assert body["errorCode"] == ""
        assert len(body["callbackId"]) == 32
        assert request.headers["sysid"] == "test-sys"
        return httpx.Response(200, json={"accepted": True})

    gateway = JavaGateway(transport=httpx.MockTransport(handler))
    ok = await gateway.report_stage(
        "task-stage-1", "parse", "success", 100, {"characters": 1234}, trace_id=""
    )
    assert ok is True
    assert len(calls) == 1


@pytest.mark.anyio
async def test_java_gateway_stage_report_is_best_effort(monkeypatch: pytest.MonkeyPatch) -> None:
    """阶段上报失败只返回 False，不抛异常，不能阻断文档处理主流程。"""
    monkeypatch.setenv("GW_SYS_ID", "test-sys")
    monkeypatch.setenv("GW_ACCESS_KEY_SECRET", "test-secret")

    async def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(503, json={"message": "unavailable"})

    gateway = JavaGateway(transport=httpx.MockTransport(handler))
    ok = await gateway.report_stage("task-stage-2", "chunk", "running", 10)
    assert ok is False
