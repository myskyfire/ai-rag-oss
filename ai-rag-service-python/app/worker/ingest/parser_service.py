"""
文档解析服务。

设计依据：
- RAG文档处理链路设计文档（解析-清洗-分片）.md — 文档解析引擎与格式支持
"""

import logging
from pathlib import Path

from app.core.config import load_settings
from app.worker.ingest.parser_registry import ParserRegistry

logger = logging.getLogger(__name__)

# 音频必须走二进制下载：此前只注册了解析器却不在集合里，会被 load_text 读成乱码
AUDIO_MODES = frozenset({"mp3", "wav", "m4a", "flac", "ogg", "aac"})

_BINARY_MODES = frozenset({
    "pdf", "pptx", "ppt", "pptm", "docx", "doc", "docm", "xlsx", "xls", "xlsm",
    "html", "htm", "mhtml", "png", "jpg", "jpeg", "tiff", "tif", "bmp", "gif", "webp",
    "ocr", "mixed",
    # WeKnora 对齐：扩展格式（zip 文本 / 结构化表格 / 富文本）
    "xmind", "csv", "epub", "odt", "ods", "odp", "rtf",
}) | AUDIO_MODES

# 常见文件扩展名 → parse_mode。预览链路与正式入库链路共用同一份映射，
# 避免两条链路对同一文件得出不同解析结论（曾导致预览一律 EMPTY_CONTENT 被误阻断）。
# 扩展名清单对齐 WeKnora 的 supportedImportFileExtensions（44 种）。
_EXT_TO_PARSE_MODE: dict[str, str] = {
    "pdf": "pdf",
    "pptx": "pptx",
    "ppt": "pptx",
    "pptm": "pptm",
    "docx": "docx",
    "doc": "docx",
    "docm": "docm",
    "xlsx": "xlsx",
    "xls": "xlsx",
    "xlsm": "xlsx",  # openpyxl 原生支持宏工作簿，复用 Excel 解析器
    "html": "html",
    "htm": "html",
    "mhtml": "mhtml",
    "markdown": "markdown",
    "md": "markdown",  # 让 Markdown 标题被识别，而非当纯文本
    "png": "mixed",
    "jpg": "mixed",
    "jpeg": "mixed",
    "tiff": "mixed",
    "tif": "mixed",
    "bmp": "mixed",
    "gif": "mixed",   # 动图取首帧，走 OCR / 多模态
    "webp": "mixed",
    # WeKnora 对齐的扩展格式
    "xmind": "xmind",
    "csv": "csv",
    "epub": "epub",
    "odt": "odt",
    "ods": "ods",
    "odp": "odp",
    "rtf": "rtf",
    "json": "text",   # JSON 以纯文本入库，保留结构字符供检索
    # 音频：映射到同名 ASR 解析器
    "mp3": "mp3",
    "wav": "wav",
    "m4a": "m4a",
    "flac": "flac",
    "ogg": "ogg",
    "aac": "aac",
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

    async def parse_source(self, source, parse_mode: str = "pdf", filename: str = "") -> dict:
        """解析字节或本地临时文件路径；支持 parse_source 的解析器（如 PDF）直接按路径读，不整份入内存。"""
        parser = self._registry.get_parser(parse_mode)
        if hasattr(parser, "parse_source"):
            logger.info(
                "【解析】文件源模式 | 格式=%s | 文件名=%s | 路径=%s",
                parse_mode, filename, isinstance(source, (str, Path)),
            )
            try:
                result = await parser.parse_source(source, filename=filename)
                logger.info(
                    "【解析】完成 | 标题=%s | 原文长度=%d | 文件=%s",
                    result.get("title", "无标题"), len(result.get("raw_text", "")), filename,
                )
                return result
            except NotImplementedError:
                pass
        if isinstance(source, (str, Path)):
            source = Path(source).read_bytes()
        return await self.parse_bytes(source, parse_mode=parse_mode, filename=filename)

    @staticmethod
    def is_binary_mode(parse_mode: str) -> bool:
        return parse_mode.lower() in _BINARY_MODES

    @staticmethod
    def is_audio_mode(parse_mode: str) -> bool:
        return parse_mode.lower() in AUDIO_MODES

    def apply_asr_overrides(self, asr_config: dict | None) -> None:
        """注入任务级 ASR 配置（来自 Java 端已解析的 KB 模型与凭据）。"""
        self._registry.apply_asr_overrides(asr_config)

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
