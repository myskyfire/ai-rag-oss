"""音频 ASR 接线测试：KB 级模型配置 → payload → AudioAsrParser → 转写文本。"""

from __future__ import annotations

from types import SimpleNamespace

import httpx
import pytest

from app.worker.ingest.asr_client import AsrClient
from app.worker.ingest.import_preview_service import ImportPreviewService
from app.worker.ingest.parser_registry import AudioAsrParser
from app.worker.ingest.parser_service import ParserService


class _FakeResponse:
    status_code = 200
    text = ""

    def __init__(self, body):
        self._body = body

    def json(self):
        return self._body

    def raise_for_status(self):
        return None


class _FakeAsyncClient:
    def __init__(self, captured, text="这是音频转写出来的正文内容，足够长以便通过预览校验。", *, timeout=None):
        self._captured = captured
        self._text = text

    async def __aenter__(self):
        return self

    async def __aexit__(self, *args):
        return None

    async def post(self, url, *, files=None, data=None, headers=None):
        self._captured.append({"url": url, "files": files, "data": data, "headers": headers})
        return _FakeResponse({"text": self._text})


def _env_pipeline():
    return SimpleNamespace(
        enable_asr=True,
        asr_api_url="https://env.invalid",
        asr_api_key="env-only-key",
        asr_model="whisper-env",
        asr_timeout=30.0,
    )


@pytest.mark.anyio
async def test_env_pipeline_config_no_longer_enables_asr(monkeypatch):
    """部署级 env/全局 pipeline 的 ASR 配置已彻底移除：无任务级 payload.asrConfig 时必须明确报错。"""
    captured = []
    monkeypatch.setattr(httpx, "AsyncClient", lambda **kw: _FakeAsyncClient(captured, **kw))

    parser = AudioAsrParser(config=_env_pipeline())
    with pytest.raises(RuntimeError, match="未启用|未配置"):
        await parser.parse_bytes(b"fake-audio-bytes", filename="meeting.mp3")
    assert captured == []


@pytest.mark.anyio
async def test_task_override_wins_over_env(monkeypatch):
    """KB 页面配置的 ASR 模型/凭据经任务级覆盖优先于部署级 env。"""
    captured = []
    monkeypatch.setattr(httpx, "AsyncClient", lambda **kw: _FakeAsyncClient(captured, **kw))

    parser = AudioAsrParser(config=_env_pipeline())
    parser.apply_asr_overrides({
        "enabled": True,
        "apiUrl": "https://team.invalid/v1",
        "apiKey": "team-only-key",
        "model": "team-whisper",
    })
    doc = await parser.parse_bytes(b"fake-audio-bytes", filename="recording.wav")

    assert doc["asr"]["model"] == "team-whisper"
    assert captured[0]["url"] == "https://team.invalid/v1/audio/transcriptions"
    assert captured[0]["headers"]["Authorization"] == "Bearer team-only-key"
    assert captured[0]["data"]["model"] == "team-whisper"


@pytest.mark.anyio
async def test_explicit_disable_blocks_env(monkeypatch):
    """页面显式关闭 ASR 时，即使全局 env 配了也不得转写。"""
    captured = []
    monkeypatch.setattr(httpx, "AsyncClient", lambda **kw: _FakeAsyncClient(captured, **kw))

    parser = AudioAsrParser(config=_env_pipeline())
    parser.apply_asr_overrides({"enabled": False})
    with pytest.raises(RuntimeError, match="未启用"):
        await parser.parse_bytes(b"fake-audio-bytes", filename="silent.mp3")
    assert captured == []


@pytest.mark.anyio
async def test_task_override_cleared_after_use(monkeypatch):
    """任务级配置用后即清，不泄漏到下一个任务。"""
    captured = []
    monkeypatch.setattr(httpx, "AsyncClient", lambda **kw: _FakeAsyncClient(captured, **kw))

    parser = AudioAsrParser(config=_env_pipeline())
    parser.apply_asr_overrides({
        "enabled": True, "apiUrl": "https://team.invalid/v1",
        "apiKey": "team-only-key", "model": "team-whisper",
    })
    await parser.parse_bytes(b"a", filename="first.mp3")
    # 第二个任务未注入 asrConfig：不再回退 env，必须明确报错且不发起第二次请求
    with pytest.raises(RuntimeError, match="未启用|未配置"):
        await parser.parse_bytes(b"b", filename="second.mp3")

    assert len(captured) == 1
    assert captured[0]["url"].startswith("https://team.invalid")


@pytest.mark.anyio
@pytest.mark.parametrize("api_url,expected", [
    ("https://asr.invalid", "https://asr.invalid/v1/audio/transcriptions"),
    ("https://asr.invalid/v1", "https://asr.invalid/v1/audio/transcriptions"),
    ("https://asr.invalid/v1/audio/transcriptions", "https://asr.invalid/v1/audio/transcriptions"),
])
async def test_asr_client_url_normalization(monkeypatch, api_url, expected):
    captured = []
    monkeypatch.setattr(httpx, "AsyncClient", lambda **kw: _FakeAsyncClient(captured, **kw))

    await AsrClient(api_url=api_url, model="whisper-1").transcribe(b"a", "a.mp3")
    assert captured[0]["url"] == expected


@pytest.mark.anyio
async def test_parser_service_applies_asr_overrides_to_registry(monkeypatch):
    captured = []
    monkeypatch.setattr(httpx, "AsyncClient", lambda **kw: _FakeAsyncClient(captured, **kw))

    service = ParserService()
    service.apply_asr_overrides({
        "enabled": True, "apiUrl": "https://team.invalid/v1", "model": "team-whisper",
    })
    doc = await service.parse_bytes(b"fake-audio", parse_mode="mp3", filename="clip.mp3")
    assert doc["asr"]["model"] == "team-whisper"
    assert captured[0]["url"] == "https://team.invalid/v1/audio/transcriptions"


@pytest.mark.anyio
async def test_import_preview_uses_payload_asr_config(monkeypatch):
    captured = []
    monkeypatch.setattr(httpx, "AsyncClient", lambda **kw: _FakeAsyncClient(captured, **kw))

    result = await ImportPreviewService().preview(
        parse_mode="text",
        filename="voice.m4a",
        raw_bytes=b"fake-audio",
        runtime_config={
            "chunkStrategy": "paragraph",
            "asrConfig": {
                "enabled": True,
                "apiUrl": "https://team.invalid/v1",
                "apiKey": "team-only-key",
                "model": "team-whisper",
            },
        },
    )
    assert result["decision"] in ("pass", "warn")
    assert "音频转写出来的正文" in result["chunks"]["samples"][0]["text"]
    assert len(captured) == 1
    assert captured[0]["data"]["model"] == "team-whisper"
