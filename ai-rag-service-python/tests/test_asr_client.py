"""音视频 ASR 骨架测试：启用条件、未配置提示、转写结果接入。"""

import asyncio
from types import SimpleNamespace

import pytest

from app.worker.ingest.asr_client import AsrClient, AsrUnavailableError
from app.worker.ingest.parser_registry import AudioAsrParser, ParserRegistry


class TestAsrClient:
    def test_disabled_without_url(self):
        client = AsrClient(api_url=None)
        assert not client.enabled
        with pytest.raises(AsrUnavailableError):
            asyncio.run(client.transcribe(b"audio"))

    def test_url_normalization_fields(self):
        client = AsrClient(api_url="http://asr:9000/", api_key="k", model="large-v3")
        assert client.api_url == "http://asr:9000"
        assert client.enabled
        assert client.model == "large-v3"


class TestAudioAsrParser:
    @pytest.mark.anyio
    async def test_disabled_raises_clear_hint(self):
        parser = AudioAsrParser(config=None)
        with pytest.raises(RuntimeError, match="ASR 未启用"):
            await parser.parse_bytes(b"audio", "meeting.mp3")

    @pytest.mark.anyio
    async def test_enabled_without_url_raises(self):
        cfg = SimpleNamespace(pipeline=SimpleNamespace(enable_asr=True, asr_api_url=None))
        parser = AudioAsrParser(config=cfg)
        with pytest.raises(RuntimeError, match="ASR 未启用"):
            await parser.parse_bytes(b"audio", "meeting.mp3")

    @pytest.mark.anyio
    async def test_transcribe_result_becomes_document(self, monkeypatch):
        cfg = SimpleNamespace(pipeline=SimpleNamespace(asr_timeout=1.0))
        parser = AudioAsrParser(config=cfg)
        parser.apply_asr_overrides({
            "enabled": True, "apiUrl": "http://asr:9000",
            "apiKey": None, "model": "whisper-1",
        })

        async def fake_transcribe(self, raw, filename):
            return "今天会议讨论了三个议题。"

        monkeypatch.setattr(AsrClient, "transcribe", fake_transcribe)
        doc = await parser.parse_bytes(b"audio", "meeting.mp3")
        assert doc["raw_text"] == "今天会议讨论了三个议题。"
        assert doc["title"] == "meeting"
        assert doc["asr"]["enabled"] is True
        assert doc["sections"][0]["content"] == "今天会议讨论了三个议题。"

    @pytest.mark.anyio
    async def test_empty_transcription_raises(self, monkeypatch):
        cfg = SimpleNamespace(pipeline=SimpleNamespace(asr_timeout=1.0))
        parser = AudioAsrParser(config=cfg)
        parser.apply_asr_overrides({
            "enabled": True, "apiUrl": "http://asr:9000",
            "apiKey": None, "model": "whisper-1",
        })

        async def fake_transcribe(self, raw, filename):
            return ""

        monkeypatch.setattr(AsrClient, "transcribe", fake_transcribe)
        with pytest.raises(RuntimeError, match="为空"):
            await parser.parse_bytes(b"audio", "silent.mp3")


def test_registry_maps_audio_extensions():
    registry = ParserRegistry(config=None)
    for ext in ("mp3", "wav", "m4a", "flac", "ogg", "aac"):
        assert isinstance(registry.get_parser(ext), AudioAsrParser)
