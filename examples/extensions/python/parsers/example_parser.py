"""示例：外部文档解析器（L2 扩展点，零改主线）。

接入方式：把本文件（或你的实现）放入 extensions/parsers/ 目录，
或设置环境变量 RAG_PARSER_EXTENSIONS_DIR 指向该目录。
ParserRegistry 启动时会扫描目录，发现 BaseParser 子类并按 SUPPORTED_MODES 注册。
"""

from app.worker.ingest.parser_registry import BaseParser


class ExampleFormatParser(BaseParser):
    # 声明支持的解析模式（对应入库任务的 parse_mode / 文件扩展名）
    SUPPORTED_MODES = ("example", "exm")

    async def parse(self, raw_text: str) -> dict:
        return {
            "title": raw_text.splitlines()[0].strip() if raw_text.strip() else "无标题",
            "raw_text": raw_text,
            "sections": [{"level": 1, "title": "Main", "content": raw_text}],
        }

    async def parse_bytes(self, raw_bytes: bytes, filename: str = "") -> dict:
        text = raw_bytes.decode("utf-8", errors="replace")
        return await self.parse(text)
