"""
元数据提取器。

设计依据：
- RAG平台参数需求文档.md §4 metadata_extraction
- RAG全链路可调参数清单与页面API对齐方案.md §4.8

定位：分块完成后的后处理步骤。对每个 chunk 提取 heading_path、tags、status_markers。
"""

import logging
import re

logger = logging.getLogger(__name__)


class MetadataExtractor:
    """从 chunk 列表提取结构化元数据。"""

    async def extract(
        self,
        chunks: list[dict],
        config: dict | None = None,
    ) -> list[dict]:
        """对每个 chunk 执行元数据提取。

        Args:
            chunks: chunk 列表，每项含 section_title, chunk_text
            config: metadata_extraction 配置
                {
                  "heading_path": {"enabled": true, "delimiter": " > "},
                  "tags": {"from_heading": true, "custom_keywords": ["合同"]},
                  "status_markers": {
                    "patterns": [{"pattern": "✅.*", "value": "confirmed"}],
                    "field_name": "confidence"
                  }
                }

        Returns:
            修改后的 chunks（原地修改 + 返回）
        """
        if not config:
            return chunks

        enabled_features = []
        if config.get("heading_path", {}).get("enabled"):
            enabled_features.append("heading_path")
        if config.get("tags"):
            enabled_features.append("tags")
        if config.get("status_markers", {}).get("patterns"):
            enabled_features.append("status_markers")

        logger.info(
            "【元数据提取】开始 | chunks=%d | 启用=%s",
            len(chunks), ",".join(enabled_features) if enabled_features else "无",
        )

        # 1. heading_path
        # 若切分阶段（title 策略）已产出真实层级路径，直接保留，不用近似栈覆盖
        if config.get("heading_path", {}).get("enabled"):
            if any(c.get("heading_path") for c in chunks):
                logger.info("【元数据提取】保留切分阶段产出的 heading_path，跳过近似重建")
            else:
                delimiter = config["heading_path"].get("delimiter", " > ")
                chunks = self._extract_heading_path(chunks, delimiter)

        # 2. tags
        if config.get("tags"):
            chunks = self._extract_tags(chunks, config["tags"])

        # 3. status_markers
        if config.get("status_markers", {}).get("patterns"):
            field_name = config["status_markers"].get("field_name", "confidence")
            chunks = self._extract_status_markers(chunks, config["status_markers"]["patterns"], field_name)

        logger.info(
            "【元数据提取】完成 | chunks=%d | 启用=%s",
            len(chunks), ",".join(enabled_features) if enabled_features else "无",
        )
        return chunks

    @staticmethod
    def _extract_heading_path(chunks: list[dict], delimiter: str) -> list[dict]:
        """从 section_title 重建标题路径。

        策略：遍历 chunks，维护标题栈。当 chunk_no 从 1 开始时，重置栈。
        """
        heading_stack: list[str] = []

        for chunk in chunks:
            section_title = chunk.get("section_title", "").strip()
            chunk_no = chunk.get("chunk_no", 1)

            # 新文档开始（chunk_no=1），重置栈
            if chunk_no == 1:
                heading_stack = []

            if section_title:
                # 检查是否为新标题（更高级别标题通常更短，或者看前缀）
                # 简化策略：如果 section_title 不同于上一个，则 push；如果相同则保持
                if not heading_stack or heading_stack[-1] != section_title:
                    # 如果标题层级更深（chunk_no 递增但 section_title 变了），push
                    heading_stack.append(section_title)
                    # 防止栈过长（最多保留 5 级）
                    if len(heading_stack) > 5:
                        heading_stack = heading_stack[-5:]

            chunk["heading_path"] = delimiter.join(heading_stack) if heading_stack else ""

        return chunks

    @staticmethod
    def _extract_tags(chunks: list[dict], tags_config: dict) -> list[dict]:
        """从标题和表头提取标签。"""
        from_heading = tags_config.get("from_heading", False)
        from_table_headers = tags_config.get("from_table_headers", False)
        custom_keywords = tags_config.get("custom_keywords", [])

        for chunk in chunks:
            tags = list(chunk.get("tags") or [])
            if isinstance(tags, (list, tuple)):
                tags = list(tags)
            else:
                tags = []

            text = chunk.get("chunk_text", "")
            section_title = chunk.get("section_title", "")

            # 从标题提取关键词
            if from_heading and section_title:
                words = re.findall(r"[\w\u4e00-\u9fff]{2,}", section_title)
                for w in words:
                    if w not in tags and len(w) >= 2:
                        tags.append(w)

            # 从表头提取关键词（简单按 | 分隔后取词）
            if from_table_headers and "|" in text:
                # 可能是表格行，取前几个词
                header_parts = text.split("|")
                for part in header_parts[:3]:
                    word = part.strip().split()[0] if part.strip() else ""
                    if word and len(word) >= 2 and word not in tags:
                        tags.append(word)

            # 自定义关键词匹配
            for kw in custom_keywords:
                if kw in text or kw in section_title:
                    if kw not in tags:
                        tags.append(kw)

            chunk["tags"] = tags

        return chunks

    @staticmethod
    def _extract_status_markers(
        chunks: list[dict],
        patterns: list[dict],
        field_name: str,
    ) -> list[dict]:
        """从文本中提取状态标记。"""
        compiled = []
        for p in patterns:
            try:
                compiled.append({
                    "regex": re.compile(p["pattern"]),
                    "value": p.get("value", "unknown"),
                })
            except re.error as e:
                logger.warning("【元数据】状态标记正则编译失败 | pattern=%s | error=%s", p.get("pattern"), e)

        if not compiled:
            return chunks

        for chunk in chunks:
            text = chunk.get("chunk_text", "")
            for cp in compiled:
                if cp["regex"].search(text):
                    chunk.setdefault("metadata", {})[field_name] = cp["value"]
                    break

        return chunks
