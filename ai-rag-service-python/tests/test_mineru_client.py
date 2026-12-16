"""MinerU 可插拔解析客户端测试：适配逻辑、公式保留、降级行为。"""

import pytest
from types import SimpleNamespace

from app.worker.ingest.mineru_client import MineruClient, MineruUnavailableError
from app.worker.ingest.parser_registry import MineruPdfParser, ParserRegistry


class TestMineruClient:
    def test_disabled_without_url(self):
        client = MineruClient(api_url=None)
        assert not client.enabled
        with pytest.raises(MineruUnavailableError):
            import asyncio
            asyncio.run(client.parse_pdf(b"pdf"))

    def test_adapt_formula_preserved(self):
        """公式以 LaTeX 保留在 raw_text，是本次补齐的核心能力。"""
        client = MineruClient(api_url="http://mineru:8000")
        payload = {
            "markdown": "引言文本\n\n$$E = mc^2$$\n\n表格后的内联公式 $x^2$ 保留。",
            "tables": [{"rows": [["a", "b"]]}],
            "page_ranges": [{"page": 1, "start": 0, "end": 40}],
        }
        result = client._adapt(payload, "paper.pdf")
        assert result["parse_engine"] == "mineru"
        assert "E = mc^2" in result["raw_text"]
        assert "$x^2$" in result["raw_text"]
        assert result["tables"] == payload["tables"]
        assert len(result["sections"]) >= 2

    def test_adapt_data_nested(self):
        client = MineruClient(api_url="http://mineru:8000")
        result = client._adapt({"data": {"content": "正文含公式 $\\alpha$"}}, "x.pdf")
        assert "\\alpha" in result["raw_text"]

    def test_adapt_rejects_empty(self):
        client = MineruClient(api_url="http://mineru:8000")
        with pytest.raises(MineruUnavailableError):
            client._adapt({}, "empty.pdf")


class TestMineruPdfParserFallback:
    @pytest.mark.asyncio
    async def test_falls_back_to_builtin_when_mineru_down(self, monkeypatch):
        """MinerU 失败必须降级回内置解析，不阻断入库。"""
        cfg = SimpleNamespace(pipeline=SimpleNamespace(
            enable_mineru=True, mineru_api_url="http://unreachable:9999",
            mineru_api_key=None, mineru_timeout=1.0,
        ))
        parser = MineruPdfParser(config=cfg)
        assert parser._client is not None

        async def fake_parse(raw, filename):
            return {"parse_engine": "builtin", "raw_text": "降级文本"}

        monkeypatch.setattr(parser._client, "parse_pdf",
                            _raise_unavailable)
        monkeypatch.setattr(parser._builtin, "parse_bytes", fake_parse)
        result = await parser.parse_bytes(b"dummy", "x.pdf")
        assert result["parse_engine"] == "builtin"

    @pytest.mark.asyncio
    async def test_no_mineru_config_uses_builtin(self):
        cfg = SimpleNamespace(pipeline=SimpleNamespace(enable_mineru=False))
        parser = MineruPdfParser(config=cfg)
        assert parser._client is None


async def _raise_unavailable(*args, **kwargs):
    raise MineruUnavailableError("模拟 MinerU 不可用")
