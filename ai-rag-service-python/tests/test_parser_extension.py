"""解析器扩展点（L2）测试：register_parser API + 目录自动发现 + 冲突保护。"""
from __future__ import annotations

import asyncio

from app.worker.ingest.parser_registry import BaseParser, ParserRegistry


class _FakeParser(BaseParser):
    async def parse(self, raw_text: str) -> dict:
        return {"title": "fake", "raw_text": raw_text, "sections": []}


def test_register_parser_adds_new_mode() -> None:
    registry = ParserRegistry()
    registry.register_parser("myformat", _FakeParser())

    assert "myformat" in registry.supported_modes()
    assert registry.extension_sources()["myformat"] == "extension"
    assert isinstance(registry.get_parser("myformat"), _FakeParser)


def test_register_parser_protects_builtin_by_default() -> None:
    registry = ParserRegistry()
    original = registry.get_parser("pdf")
    registry.register_parser("pdf", _FakeParser())

    assert registry.get_parser("pdf") is original, "默认不允许覆盖内置解析器"


def test_register_parser_override_when_explicit() -> None:
    registry = ParserRegistry()
    registry.register_parser("md", _FakeParser(), override=True)

    assert isinstance(registry.get_parser("md"), _FakeParser)
    assert registry.extension_sources()["md"] == "extension"


def test_discover_from_directory(tmp_path) -> None:
    """外部模块定义 BaseParser 子类 + SUPPORTED_MODES，应被自动发现。"""
    module = tmp_path / "my_parser.py"
    module.write_text(
        "from app.worker.ingest.parser_registry import BaseParser\n"
        "class CustomParser(BaseParser):\n"
        "    SUPPORTED_MODES = ('custom-a', 'custom-b')\n"
        "    async def parse(self, raw_text):\n"
        "        return {'title': 'custom', 'raw_text': raw_text, 'sections': []}\n",
        encoding="utf-8",
    )

    registry = ParserRegistry(extensions_dir=str(tmp_path))

    assert "custom-a" in registry.supported_modes()
    assert "custom-b" in registry.supported_modes()
    assert registry.extension_sources()["custom-a"] == "extension"
    result = asyncio.run(registry.get_parser("custom-b").parse("x"))
    assert result["title"] == "custom"


def test_missing_directory_is_noop(tmp_path) -> None:
    """扩展目录不存在时静默跳过，内置解析器不受影响。"""
    registry = ParserRegistry(extensions_dir=str(tmp_path / "not-exist"))

    assert "pdf" in registry.supported_modes()
    assert "text" in registry.supported_modes()


def test_bad_extension_file_does_not_break_startup(tmp_path) -> None:
    """单个扩展模块报错不影响其他解析器和主流程。"""
    (tmp_path / "broken.py").write_text("raise RuntimeError('boom')\n", encoding="utf-8")
    (tmp_path / "good.py").write_text(
        "from app.worker.ingest.parser_registry import BaseParser\n"
        "class GoodParser(BaseParser):\n"
        "    SUPPORTED_MODES = ('good-mode',)\n"
        "    async def parse(self, raw_text):\n"
        "        return {'title': 'good', 'raw_text': raw_text, 'sections': []}\n",
        encoding="utf-8",
    )

    registry = ParserRegistry(extensions_dir=str(tmp_path))

    assert "good-mode" in registry.supported_modes()
    assert "pdf" in registry.supported_modes()
