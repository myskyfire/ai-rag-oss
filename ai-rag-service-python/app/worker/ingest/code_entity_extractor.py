"""
代码实体提取器。

设计依据：
- RAG平台参数需求文档.md §2 code_entity_extraction
- RAG全链路可调参数清单与页面API对齐方案.md §4.7

定位：分块完成后的后处理步骤。对每个 chunk 的文本进行正则匹配，
提取代码路径、类名、表名等实体到独立 code_entities 字段。
"""

import logging
import re

logger = logging.getLogger(__name__)


class CodeEntityExtractor:
    """从 chunk 文本中提取代码实体（文件路径、类名、表名等）。"""

    async def extract(
        self,
        chunks: list[dict],
        config: dict | None = None,
    ) -> list[dict]:
        """对每个 chunk 执行代码实体提取。

        Args:
            chunks: chunk 列表，每项含 chunk_text
            config: code_entity_extraction 配置
                {
                  "enabled": true,
                  "patterns": [
                    {
                      "pattern": "`([\\\\w/-]+\\\\.(java|xml))`",
                      "entity_type": "file_path",
                      "extract_filename": true,
                      "extract_package": true,
                      "extract_module": true
                    }
                  ]
                }

        Returns:
            修改后的 chunks（原地修改 + 返回），每项新增 code_entities 字段
        """
        if not config:
            return chunks
        if not config.get("enabled"):
            return chunks
        patterns = config.get("patterns", [])
        if not patterns:
            return chunks

        compiled_patterns = []
        for p in patterns:
            try:
                compiled_patterns.append({
                    "regex": re.compile(p["pattern"]),
                    "entity_type": p.get("entity_type", "unknown"),
                    "extract_filename": p.get("extract_filename", False),
                    "extract_package": p.get("extract_package", False),
                    "extract_module": p.get("extract_module", False),
                })
            except re.error as e:
                logger.warning("【代码实体】正则编译失败 | pattern=%s | error=%s", p.get("pattern"), e)
                continue

        if not compiled_patterns:
            return chunks

        total_entities = 0
        for chunk in chunks:
            text = chunk.get("chunk_text", "")
            if not text:
                chunk["code_entities"] = []
                continue

            entities = []
            for cp in compiled_patterns:
                for m in cp["regex"].finditer(text):
                    entity = {"entity_type": cp["entity_type"], "full_match": m.group(0)}
                    full_value = m.group(1) if m.lastindex and m.lastindex >= 1 else m.group(0)

                    # Extract sub-parts
                    if cp["extract_filename"] and "/" in full_value:
                        entity["filename"] = full_value.rsplit("/", 1)[-1]
                    if cp["extract_package"] and "/" in full_value:
                        parts = full_value.split("/")
                        # Find "java" or "src" marker and extract package
                        for marker in ("/java/", "/src/", "/main/"):
                            if marker in full_value:
                                pkg_part = full_value.split(marker, 1)[-1]
                                pkg_parts = pkg_part.rsplit("/", 1)[0] if "/" in pkg_part else pkg_part
                                entity["package"] = pkg_parts.replace("/", ".")
                                break
                    if cp["extract_module"] and "/" in full_value:
                        entity["module"] = full_value.split("/", 1)[0]

                    entities.append(entity)
                    total_entities += 1

            chunk["code_entities"] = entities

        if total_entities > 0:
            logger.info(
                "【代码实体】提取完成 | chunks=%d | entities=%d | patterns=%d",
                len(chunks), total_entities, len(compiled_patterns),
            )
        return chunks
