"""
Query 改写 Worker。

设计依据：
- RAG检索与问答链路详细设计文档.md — 查询改写链路
- RAG内部接口协议（Java↔Python）.md §3 — Java 调 Python rewrite

一期：基于规则的标准化 + 基础停用词移除 + 简繁统一 + 数字归一化 + 代词补全。
后续模型服务就绪后升级为 LLM 改写。
"""

import logging
import re

logger = logging.getLogger(__name__)


class RewriteWorker:
    """
    Query 改写 Worker。
    能力：去噪 → 简繁统一 → 数字归一化 → 代词补全 → 停用词移除。
    """

    _STOPWORDS = frozenset(
        ["的", "了", "是", "在", "有", "和", "与", "或", "也", "就", "都", "而", "及", "等",
         "the", "a", "an", "is", "are", "was", "were", "be", "been", "being",
         "in", "on", "at", "to", "for", "of", "with", "by", "from", "into",
         "请问", "我想知道", "告诉我", "能不能", "可以", "帮忙", "查询"]
    )

    # 简繁体映射（高频字）
    _TRAD_TO_SIMP: dict[str, str] = {
        "個": "个", "們": "们", "來": "来", "時": "时", "會": "会", "說": "说", "過": "过",
        "對": "对", "關": "关", "體": "体", "機": "机", "點": "点", "發": "发", "開": "开",
        "學": "学", "實": "实", "報": "报", "電": "电", "頭": "头", "為": "为", "與": "与",
        "問題": "问题", "錯誤": "错误", "配置": "配置", "用戶": "用户", "系統": "系统",
        "網絡": "网络", "數據": "数据", "資料": "资料", "文件": "文件", "支持": "支持",
    }

    # 代词映射
    _PRONOUN_PATTERNS = [
        (re.compile(r"(它|他|这个|那个)\s*是\s*(什么|怎么|啥)"), r"\1的具体信息"),
        (re.compile(r"(它|他)的\s*(原因|问题|配置)"), r"故障原因"),
        (re.compile(r"上面的?那个"), "上述"),
        (re.compile(r"(帮我查|查查|查一下|搜一下)\s*"), ""),
        (re.compile(r"^(什么|怎么|如何|为什么)\s*"), r"\1 "),
    ]

    async def rewrite(self, query: str, trace_id: str | None = None) -> str:
        """返回规范化、去噪后的查询。"""
        if not query:
            return ""
        original = query

        logger.info("【查询改写】Worker开始 | trace_id=%s | query=%.80s", trace_id, original)

        # 1. 标准化空白字符
        q = re.sub(r"\s+", " ", query.strip())

        # 2. 简繁体统一
        q = self._simplify_chinese(q)

        # 3. 数字归一化：中文数字 → 阿拉伯数字
        q = self._normalize_numbers(q)

        # 4. 代词补全：模糊指代替换
        q = self._resolve_pronouns(q)

        # 5. 去除标点，保留中英文数字和空格
        q = re.sub(r"[^\w\s\u4e00-\u9fff]", " ", q)
        q = re.sub(r"\s+", " ", q).strip()

        # 6. 停用词移除（保持轻量化）
        tokens = q.split()
        filtered = [t for t in tokens if t.lower() not in self._STOPWORDS]
        if filtered:
            q = " ".join(filtered)

        logger.debug("【查询改写】查询已重写 | trace_id=%s | original=%.80s | rewritten=%.100s", trace_id, original, q)
        logger.info(
            "【查询改写】Worker完成 | trace_id=%s | 改写前=%.80s | 改写后=%.100s",
            trace_id, original, q,
        )
        return q

    @classmethod
    def _simplify_chinese(cls, text: str) -> str:
        """简繁体统一：仅对高频差异字做替换。"""
        result = list(text)
        # 长词组优先替换
        for phrase_len in [2, 1]:
            for trad, simp in sorted(cls._TRAD_TO_SIMP.items(), key=lambda x: len(x[0]), reverse=True):
                text = text.replace(trad, simp)
        return text

    @staticmethod
    def _normalize_numbers(text: str) -> str:
        """中文数字 → 阿拉伯数字（常见简化）。"""
        cn_num_map = {"零": "0", "一": "1", "二": "2", "三": "3", "四": "4",
                       "五": "5", "六": "6", "七": "7", "八": "8", "九": "9",
                       "十": "10", "百": "100", "千": "1000", "万": "10000"}
        # 简单替换：单个中文数字字符
        for cn, ar in cn_num_map.items():
            text = text.replace(cn, ar)
        return text

    @staticmethod
    def _resolve_pronouns(text: str) -> str:
        """代词补全：模糊指代替换为具体说法。"""
        for pattern, replacement in RewriteWorker._PRONOUN_PATTERNS:
            text = pattern.sub(replacement, text)
        return text

