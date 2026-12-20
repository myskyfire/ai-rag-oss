"""查询侧图片 OCR 端点单测（图文问答模式2）。"""
import base64

import pytest
from fastapi.testclient import TestClient

from app.main import app
from app.core.config import load_settings

client = TestClient(app)
SERVICE_PREFIX = f"/{load_settings().service_code}"
OCR_URL = f"{SERVICE_PREFIX}/internal/search/ocr"


def _img(mark: str) -> str:
    return "data:image/png;base64," + base64.b64encode(mark.encode()).decode()


def test_ocr_merges_multiple_images(monkeypatch):
    """多图并发抽取，按序合并非空文字。"""
    import app.api.internal.routes as routes

    async def fake_call_vision(*, image_bytes, filename, **kwargs):
        mark = image_bytes.decode()
        return {"A": "第一张的文字", "B": "No text content.", "C": "第三张的文字"}.get(mark)

    monkeypatch.setattr("app.worker.ingest.vision_ocr.call_vision", fake_call_vision)

    resp = client.post(OCR_URL, json={
        "images": [{"base64": _img("A")}, {"base64": _img("B")}, {"base64": _img("C")}],
        "model_params": {"model": "qwen-vision", "api_url": "http://x/v1"},
    })
    assert resp.status_code == 200
    data = resp.json()
    assert len(data["results"]) == 3
    assert [r["index"] for r in data["results"]] == [0, 1, 2]
    assert all(r["ok"] for r in data["results"])
    assert data["results"][1]["text"] == ""  # 无文字归一为空
    assert "第一张的文字" in data["merged_text"]
    assert "第三张的文字" in data["merged_text"]
    assert "No text content" not in data["merged_text"]


def test_ocr_single_image_failure_not_blocking_batch(monkeypatch):
    """单图抛异常不阻断其他图片（fail-soft）。"""
    import app.api.internal.routes as routes

    async def fake_call_vision(*, image_bytes, filename, **kwargs):
        mark = image_bytes.decode()
        if mark == "BAD":
            raise RuntimeError("vision down")
        return "正常文字"

    monkeypatch.setattr("app.worker.ingest.vision_ocr.call_vision", fake_call_vision)

    resp = client.post(OCR_URL, json={
        "images": [{"base64": _img("BAD")}, {"base64": _img("OK")}],
        "model_params": {"model": "qwen-vision", "api_url": "http://x/v1"},
    })
    assert resp.status_code == 200
    data = resp.json()
    assert data["results"][0]["ok"] is False
    assert data["results"][0]["text"] == ""
    assert data["results"][1]["ok"] is True
    assert data["results"][1]["text"] == "正常文字"
    assert data["merged_text"] == "正常文字"


def test_ocr_missing_model_params_degrades_empty(monkeypatch):
    """未提供视觉模型配置时不报错，返回空结果（call_vision 内部 fail-soft）。"""
    async def fake_call_vision(*, image_bytes, filename, **kwargs):
        return None

    monkeypatch.setattr("app.worker.ingest.vision_ocr.call_vision", fake_call_vision)

    resp = client.post(OCR_URL, json={"images": [{"base64": _img("A")}]})
    assert resp.status_code == 200
    data = resp.json()
    assert data["results"][0]["text"] == ""
    assert data["merged_text"] == ""
