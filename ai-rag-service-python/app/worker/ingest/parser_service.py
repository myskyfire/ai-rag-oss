"""
文档解析服务。

设计依据：
- RAG文档处理链路设计文档（解析-清洗-分片）.md — 文档解析引擎与格式支持
"""

import logging

from app.core.config import load_settings
from app.worker.ingest.parser_registry import ParserRegistry

logger = logging.getLogger(__name__)

_BINARY_MODES = frozenset({"pdf", "pptx", "ppt", "docx", "doc", "xlsx", "xls", "html", "htm", "png", "jpg", "jpeg", "tiff", "bmp", "ocr", "mixed"})

# 常见文件扩展名 → parse_mode。预览链路与正式入库链路共用同一份映射，
# 避免两条链路对同一文件得出不同解析结论（曾导致预览一律 EMPTY_CONTENT 被误阻断）。
_EXT_TO_PARSE_MODE: dict[str, str] = {
    "pdf": "pdf",
    "pptx": "pptx",
    "ppt": "pptx",
    "docx": "docx",
    "doc": "docx",
    "xlsx": "xlsx",
    "xls": "xlsx",
    "html": "html",
    "htm": "html",
    "png": "mixed",
    "jpg": "mixed",
    "jpeg": "mixed",
    "tiff": "mixed",
    "tif": "mixed",
    "bmp": "mixed",
}


class ParserService:
    def __init__(self) -> None:
        settings = load_settings()
        self._registry = ParserRegistry(config=settings.pipeline)

    async def parse_text(self, raw_text: str, parse_mode: str = "text", filename: str = "") -> dict:
        parser = self._registry.get_parser(parse_mode)
        extra = f" | 文件={filename}" if filename else ""
        logger.info("【解析】文本模式 | 格式=%s | 原文长度=%d%s", parse_mode, len(raw_text), extra)
        result = await parser.parse(raw_text)
        logger.info(
            "【解析】完成 | 标题=%s | sections=%d%s",
            result.get("title", "无标题"), len(result.get("sections", [])), extra,
        )
        return result

    async def parse_bytes(self, raw_bytes: bytes, parse_mode: str = "pdf", filename: str = "") -> dict:
        parser = self._registry.get_parser(parse_mode)
        logger.info(
            "【解析】二进制模式 | 格式=%s | 文件名=%s | 大小=%d bytes",
            parse_mode, filename, len(raw_bytes),
        )
        try:
            result = await parser.parse_bytes(raw_bytes, filename=filename)
            logger.info(
                "【解析】完成 | 标题=%s | 原文长度=%d | 文件=%s",
                result.get("title", "无标题"), len(result.get("raw_text", "")), filename,
            )
            return result
        except NotImplementedError:
            logger.warning(
                "【解析】parse_bytes 未实现，回退UTF-8解码 | 格式=%s",
                parse_mode,
            )
            text = raw_bytes.decode("utf-8", errors="replace")
            return await parser.parse(text)

    @staticmethod
    def is_binary_mode(parse_mode: str) -> bool:
        return parse_mode.lower() in _BINARY_MODES

    @staticmethod
    def fix_parse_mode(parse_mode: str, file_name: str | None) -> str:
        """按文件扩展名修正 text 模式，兼容前端对非图片文件一律传 text 的旧行为。

        只对显式 ``text``（或空值）做修正，用户手动选择的解析模式保持不变。
        ``file_name`` 可以是纯文件名，也可以是带路径的 object_key。
        """
        if not file_name:
            return parse_mode
        ext = file_name.rsplit(".", 1)[-1].lower() if "." in file_name else ""
        expected = _EXT_TO_PARSE_MODE.get(ext)
        if expected and (not parse_mode or parse_mode == "text"):
            logger.info("【解析】按扩展名修正 parse_mode | text → %s | 文件=%s", expected, file_name)
            return expected
        return parse_mode
