"""
切片质量检查服务。

设计依据：
- RAG文档处理链路设计文档（解析-清洗-分片）.md — 分块质量检查
- 切片策略升级详细实现方案 — 2.3 切片质量检查增强
- 检查规则：最小/最大长度、空白比、是否完整句子、是否孤立表格行、
  重复检测（Jaccard）、代码质量、语义连贯性、质量分

在 chunk_service 完成分块后调用，对不满足质量要求的分块标记或拒绝。
"""

import logging
import re
from dataclasses import dataclass, field

logger = logging.getLogger(__name__)


@dataclass
class ChunkQualityCheck:
    """分块质量检查结果。

    - warnings: 不致命的问题（仅记录，不丢弃）
    - errors:   致命问题（触发丢弃）
    - verified: False 表示存在致命错误，应丢弃该分块
    - quality_score: 0.0-1.0 的综合质量分
    - duplicate_of: 如果是重复分块，指向被重复的 chunk_no
    """

    verified: bool = True
    warnings: list[str] = field(default_factory=list)
    errors: list[str] = field(default_factory=list)
    quality_score: float = 1.0
    duplicate_of: int | None = None

    def add_warning(self, msg: str) -> None:
        """添加非致命警告，保留分块。"""
        self.warnings.append(msg)

    def add_error(self, msg: str) -> None:
        """添加致命错误，丢弃分块。"""
        self.errors.append(msg)
        self.verified = False


class ChunkQualityChecker:
    """切片质量检查器。

    设计原则：
    - 只有「空内容」「重复内容」等致命缺陷才丢弃分块
    - 噪音/长度/格式等问题仅记录警告，保留分块（避免断档导致下游索引不完整）
    - 用户可通过前端「高级参数微调」提高清洗程度来减少警告
    """

    MIN_CHARS = 10         # 最小字符数，低于此值仅告警
    MAX_CHARS = 4000       # 最大字符数，超长的仅告警
    MAX_NOISE_RATIO = 0.6  # 噪音占比告警阈值
    MIN_ALPHANUM_RATIO = 0.2  # 最低有效字符比告警阈值
    MIN_TABLE_ROWS = 2     # 表格最少行数（不含表头）

    # 新增质量检查阈值
    DUPLICATE_JACCARD_THRESHOLD = 0.85  # Jaccard 相似度超过此值视为重复
    BROKEN_SENTENCE_ENDS = frozenset({'.', '。', '!', '！', '?', '？', ')', '）',
                                       '"', '"', '\'', '\'', ':', '：', ';', '；',
                                       '}', '】', '》', '\n', '\r'})
    BROKEN_SENTENCE_ENDS_STRINGS = frozenset({
        # 中文自然结尾
        '。', '！', '？', '；', '：',
        # 英文自然结尾
        '.', '!', '?', ';', ':',
        # 括号结尾
        ')', '）', '"', '"', '\'', '\'', '】', '》', '}',
        # 换行结尾
        '\n', '\r',
        # 代码块结尾
        '```', '*/',
    })

    def check(self, chunks: list[dict]) -> list[dict]:
        """对分块列表做质量检查：仅丢弃致命错误分块，其余保留并附加警告。

        下游 ingest_dispatcher 会在此之后重新分配 chunk_no/chunk_id，
        确保最终序号连续。
        """
        if not chunks:
            return []

        valid: list[dict] = []
        total_warnings = 0
        total_errors = 0
        dropped_indices: list[int] = []

        # 预先计算所有 chunk 的词语集合（用于重复检测）
        all_word_sets: list[tuple[int, set]] = []
        for idx, ch in enumerate(chunks):
            words = self._tokenize_for_jaccard(ch.get("content", ""))
            all_word_sets.append((idx, words))

        for idx, ch in enumerate(chunks):
            check = self._check_one(ch)
            if not check.verified:
                dropped_indices.append(idx + 1)
                total_errors += len(check.errors)
                logger.warning(
                    "【切片质量】致命缺陷 — 丢弃 chunk_id=%s | 序号=%d | 原因=%s",
                    ch.get("chunk_id", "unknown"), idx + 1, "; ".join(check.errors),
                )
                continue

            # 重复检测
            dup_check = self._check_duplicates(idx, all_word_sets, valid)
            if dup_check:
                check.add_error(dup_check["message"])
                check.verified = False
                check.duplicate_of = dup_check.get("duplicate_of")
                dropped_indices.append(idx + 1)
                total_errors += 1
                logger.warning(
                    "【切片质量】重复分块 — 丢弃 chunk_id=%s | 序号=%d | %s",
                    ch.get("chunk_id", "unknown"), idx + 1, dup_check["message"],
                )
                continue

            # 代码专项检查
            if ch.get("chunk_type") == "code":
                code_warnings = self._check_code_quality(ch)
                for w in code_warnings:
                    check.add_warning(w)

            # 断句检查
            broken = self._check_broken_sentence(ch)
            if broken:
                check.add_warning(broken)

            # 计算质量分
            check.quality_score = self._calc_quality_score(check.warnings)

            ch["quality_warnings"] = check.warnings
            ch["quality_errors"] = check.errors
            ch["quality_score"] = check.quality_score
            if check.duplicate_of is not None:
                ch["duplicate_of"] = check.duplicate_of

            valid.append(ch)
            total_warnings += len(check.warnings)

        if dropped_indices:
            logger.warning(
                "【切片质量】丢弃序号=%s（致命错误=%d）| 保留=%d/%d",
                dropped_indices, total_errors, len(valid), len(chunks),
            )

        if valid:
            wrn_suffix = f" | 带警告={total_warnings}" if total_warnings > 0 else ""
            avg_score = sum(c.get("quality_score", 1.0) for c in valid) / len(valid)
            logger.info(
                "【切片质量】检查完成 | 总输入=%d | 有效=%d | 丢弃=%d | 平均质量分=%.2f%s",
                len(chunks), len(valid), len(chunks) - len(valid), avg_score, wrn_suffix,
            )
        return valid

    def _check_one(self, chunk: dict) -> ChunkQualityCheck:
        check = ChunkQualityCheck()
        content = (chunk.get("content") or "").strip()
        chunk_type = chunk.get("chunk_type", "text")

        # ===== 致命错误：真正需要丢弃的 =====
        if not content:
            check.add_error("空内容")
            return check

        char_count = len(content)

        # ===== 非致命警告：仅记录，不丢弃 =====

        # 1. 长度检查（仅告警）
        if char_count < self.MIN_CHARS:
            check.add_warning(f"过短 ({char_count} < {self.MIN_CHARS} 字符)")
        if char_count > self.MAX_CHARS:
            check.add_warning(f"过长 ({char_count} > {self.MAX_CHARS} 字符)")

        # 2. 噪音检查：空格/标点占比
        #    注意：regex [^\w一-鿿] 已同时覆盖空白和标点，
        #    所以只统计一次，避免双重计数导致噪音比虚高。
        noise_chars = len(re.findall(r"[^\w一-鿿]", content))
        noise_ratio = noise_chars / max(char_count, 1)
        if noise_ratio > self.MAX_NOISE_RATIO:
            check.add_warning(f"噪音占比偏高 ({noise_ratio:.1%} > {self.MAX_NOISE_RATIO:.0%})")

        # 3. 有效字符比
        alphanum = len(re.findall(r"[\w一-鿿]", content))
        alphanum_ratio = alphanum / max(char_count, 1)
        if alphanum_ratio < self.MIN_ALPHANUM_RATIO:
            check.add_warning(f"有效字符比偏低 ({alphanum_ratio:.1%} < {self.MIN_ALPHANUM_RATIO:.0%})")

        # 4. 表格专项检查
        if chunk_type == "table":
            rows = content.strip().split("\n")
            data_rows = [r for r in rows if "---" not in r and r.strip()]
            if len(data_rows) < self.MIN_TABLE_ROWS:
                check.add_warning(f"表格行数不足 ({len(data_rows)} < {self.MIN_TABLE_ROWS})")

        # 5. FAQ 专项检查
        if chunk_type == "faq":
            has_q = bool(re.search(r"(?i)(Q[:：]|问[:：]|【[问Q]】)", content))
            has_a = bool(re.search(r"(?i)(A[:：]|答[:：]|【[答A]】)", content))
            if has_q and not has_a:
                check.add_warning("FAQ 分块仅含问题无答案")
            if not has_q and not has_a:
                check.add_warning("FAQ 分块无 Q/A 标记")

        return check

    # ── 重复检测 ──────────────────────────────────────────────

    def _check_duplicates(
        self, idx: int, all_word_sets: list[tuple[int, set]], valid_chunks: list[dict],
    ) -> dict | None:
        """检测当前 chunk 是否与已通过检查的 chunk 重复。

        使用 Jaccard 相似度（基于词语集合），阈值 > 0.85 视为重复。

        Returns:
            重复时返回 {"message": ..., "duplicate_of": int}，否则 None。
        """
        if idx >= len(all_word_sets):
            return None

        _, current_words = all_word_sets[idx]
        if len(current_words) == 0:
            return None

        for vch in valid_chunks:
            other_idx = vch.get("chunk_no", 0) - 1  # chunk_no 是 1-based
            if other_idx < 0 or other_idx >= len(all_word_sets):
                continue

            _, other_words = all_word_sets[other_idx]
            if len(other_words) == 0:
                continue

            intersection = len(current_words & other_words)
            union = len(current_words | other_words)
            jaccard = intersection / max(union, 1)

            if jaccard > self.DUPLICATE_JACCARD_THRESHOLD:
                return {
                    "message": f"与 chunk#{vch.get('chunk_no', '?')} 重复 (Jaccard={jaccard:.2f})",
                    "duplicate_of": vch.get("chunk_no"),
                }

        return None

    @staticmethod
    def _tokenize_for_jaccard(text: str) -> set:
        """对文本做简单的 n-gram 分词，用于 Jaccard 相似度计算。

        中文使用 2-gram 字符级切分，英文/数字使用空格切分。
        """
        if not text:
            return set()

        tokens: set = set()

        # 英文/数字词：按空白切分
        alpha_words = re.findall(r'[a-zA-Z0-9_]+', text)
        tokens.update(w.lower() for w in alpha_words if len(w) >= 2)

        # 中文 2-gram：连续中文字符对
        chinese_chars = re.findall(r'[一-鿿㐀-䶿]', text)
        for i in range(len(chinese_chars) - 1):
            tokens.add(chinese_chars[i] + chinese_chars[i + 1])

        # 补充：如果分词结果太少（短文本），使用 3-gram 字符级
        if len(tokens) < 5:
            for i in range(len(text) - 2):
                tokens.add(text[i:i + 3].strip())

        return tokens

    # ── 代码质量检查 ──────────────────────────────────────────

    @staticmethod
    def _check_code_quality(chunk: dict) -> list[str]:
        """代码分块专项质量检查。

        检查项：
        - 缺少语法特征（标记为 code 但内容不像代码）
        - 缩进混用空格和 Tab
        """
        warnings: list[str] = []
        content = chunk.get("content", "")

        if not content:
            return warnings

        # 1. 缺少语法特征
        code_feature_patterns = [
            r'(def\s+|class\s+|import\s+|from\s+\S+\s+import|function\s+|'
            r'public\s+|private\s+|protected\s+|const\s+|let\s+|var\s+|'
            r'export\s+|require\s*\(|#include\s+|package\s+|@\w+|'
            r'\{|}|\bif\b|\bfor\b|\bwhile\b|\breturn\b)',
        ]
        has_code_feature = any(
            re.search(pat, content) for pat in code_feature_patterns
        )
        if not has_code_feature:
            warnings.append("code_no_syntax: 标记为代码但缺少语法特征")

        # 2. 缩进混用
        lines = content.split('\n')
        has_tab_indent = False
        has_space_indent = False
        for line in lines:
            stripped = line.lstrip()
            if stripped and stripped != line:
                leading = line[:len(line) - len(stripped)]
                if '\t' in leading:
                    has_tab_indent = True
                if leading.startswith('  ') or leading.startswith('    '):
                    has_space_indent = True
        if has_tab_indent and has_space_indent:
            warnings.append("code_mixed_indent: 缩进混用空格和Tab")

        return warnings

    # ── 断句检查 ──────────────────────────────────────────────

    @staticmethod
    def _check_broken_sentence(chunk: dict) -> str | None:
        """检查分块首尾是否以不完整句子开始/结束。

        规则：
        - 首句以逗号、顿号、连接词开头 → 可能是不完整句子
        - 尾句不以句号/问号/叹号/换行/代码块结束 → 可能被截断
        """
        content = chunk.get("content", "").strip()
        if not content:
            return None

        issues: list[str] = []

        # 首句检查：截取前 30 字符
        first_chars = content[:30].strip()
        if first_chars:
            first_char = first_chars[0]
            if first_char in {'，', ',', '、', '）', ')', '》', '】', '}', '>'}:
                issues.append("开头可能是被截断的续句")

        # 尾句检查：截取后 30 字符
        last_chars = content[-30:].strip()
        if last_chars:
            last_char = last_chars[-1]
            # 自然结束符
            natural_ends = {'.', '。', '!', '！', '?', '？', '\n', '\r'}
            # 括号/引号闭合也算自然
            closing_chars = {')', '）', '"', '"', '\'', '\'', '】', '》', '}', ':', '：', ';', '；'}

            if last_char not in natural_ends and last_char not in closing_chars:
                # 代码块结尾 ` ``` ` 也算自然
                if not content.rstrip().endswith('```') and not content.rstrip().endswith('*/'):
                    # 中文逗号结尾肯定是不完整
                    if last_char in {'，', ',', '、', '（', '(', '《', '【', '{', '<'}:
                        issues.append("结尾可能是不完整句子")

        return "; ".join(issues) if issues else None

    # ── 综合质量分计算 ────────────────────────────────────────

    @staticmethod
    def _calc_quality_score(warnings: list[str]) -> float:
        """根据警告类型计算综合质量分 (0.0-1.0)。

        每种警告类型有固定的扣分量，总分不低于 0.0。
        """
        deductions: dict[str, float] = {
            "too_short": 0.1,
            "too_long": 0.05,
            "high_noise": 0.2,
            "low_alphanum": 0.15,
            "code_no_syntax": 0.1,
            "code_mixed_indent": 0.05,
            "semantic_score_low": 0.2,
            "broken_sentence": 0.05,
            "few_table_rows": 0.05,
            "faq_q_without_a": 0.15,
            "duplicate_content": 0.3,
        }

        score = 1.0
        for warning in warnings:
            # 匹配警告类型
            for key, deduction in deductions.items():
                # 用下划线匹配（warning 消息可能是中文）
                if key == "too_short" and "过短" in warning:
                    score -= deduction
                    break
                elif key == "too_long" and "过长" in warning:
                    score -= deduction
                    break
                elif key == "high_noise" and "噪音" in warning:
                    score -= deduction
                    break
                elif key == "low_alphanum" and "有效字符" in warning:
                    score -= deduction
                    break
                elif key == "code_no_syntax" and "缺少语法特征" in warning:
                    score -= deduction
                    break
                elif key == "code_mixed_indent" and "缩进混用" in warning:
                    score -= deduction
                    break
                elif key == "broken_sentence" and ("截断" in warning or "不完整" in warning):
                    score -= deduction
                    break
                elif key == "few_table_rows" and "表格行数" in warning:
                    score -= deduction
                    break
                elif key == "faq_q_without_a" and "仅含问题" in warning:
                    score -= deduction
                    break

        return max(0.0, round(score, 4))
