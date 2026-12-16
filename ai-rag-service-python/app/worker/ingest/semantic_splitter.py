"""
语义边界切片器。

使用 LLM（Haiku 4.5）批量检测段落间的语义边界，实现话题/章节感知的文档切分。

设计依据：
- 切片策略升级详细实现方案 — 2.1 语义边界切片
"""

import asyncio
import json
import logging
import time
from dataclasses import dataclass
from typing import Optional

logger = logging.getLogger(__name__)


@dataclass
class SemanticBoundaryDecision:
    """LLM 对单个候选边界的判定结果。"""

    boundary_id: int
    is_semantic_boundary: bool
    confidence: float = 1.0


@dataclass
class SemanticSplitResult:
    """语义切分结果。"""

    boundaries: list[int]  # 语义边界所在的段落索引列表
    model_used: str
    total_candidates: int
    decisions: list[SemanticBoundaryDecision]
    latency_ms: float
    degraded: bool = False
    degrade_reason: str = ""


class SemanticSplitter:
    """基于 LLM 的语义边界检测器。

    使用方式::

        splitter = SemanticSplitter(llm_endpoint="http://...", llm_model="claude-haiku-4-5")
        boundaries = splitter.detect_boundaries(paragraphs)
        # boundaries 是段落索引列表，在这些位置之后切分
    """

    # 合并超短段落的阈值（字符数）
    _MIN_PARA_CHARS = 50

    # 每批最多提交的候选边界数
    _DEFAULT_BATCH_SIZE = 20

    # LLM 调用超时（毫秒）
    _DEFAULT_TIMEOUT_MS = 5000

    # 语义边界的最小置信度阈值
    _MIN_CONFIDENCE = 0.5

    # 最少段落数才启用语义切分（太少没必要调 LLM）
    _MIN_PARAGRAPHS_FOR_SEMANTIC = 3

    def __init__(
        self,
        llm_endpoint: str,
        llm_model: str = "claude-haiku-4-5",
        llm_api_key: str = "",
        batch_size: int = 20,
        timeout_ms: int = 5000,
    ):
        self.llm_endpoint = llm_endpoint
        self.llm_model = llm_model
        self.llm_api_key = llm_api_key
        self.batch_size = batch_size
        self.timeout_ms = timeout_ms

    def should_use_semantic(self, paragraphs: list[str]) -> bool:
        """判断是否值得启用语义切分。"""
        return len(paragraphs) >= self._MIN_PARAGRAPHS_FOR_SEMANTIC

    def detect_boundaries(self, paragraphs: list[str]) -> SemanticSplitResult:
        """检测段落间的语义边界。

        Args:
            paragraphs: 段落文本列表（已按双换行切分并合并超短段落）。

        Returns:
            SemanticSplitResult，包含边界位置列表及判定详情。
        """
        t0 = time.monotonic()

        if not self.should_use_semantic(paragraphs):
            logger.info(
                "【语义切分】段落数=%d < %d，跳过 LLM，降级为 paragraph 策略",
                len(paragraphs), self._MIN_PARAGRAPHS_FOR_SEMANTIC,
            )
            return SemanticSplitResult(
                boundaries=[],
                model_used="none",
                total_candidates=0,
                decisions=[],
                latency_ms=(time.monotonic() - t0) * 1000,
                degraded=True,
                degrade_reason=f"too_few_paragraphs ({len(paragraphs)} < {self._MIN_PARAGRAPHS_FOR_SEMANTIC})",
            )

        # Step 1: 合并超短段落
        merged = self._merge_short_paragraphs(paragraphs)
        if len(merged) < self._MIN_PARAGRAPHS_FOR_SEMANTIC:
            return SemanticSplitResult(
                boundaries=[],
                model_used="none",
                total_candidates=0,
                decisions=[],
                latency_ms=(time.monotonic() - t0) * 1000,
                degraded=True,
                degrade_reason=f"too_few_paragraphs_after_merge ({len(merged)} < {self._MIN_PARAGRAPHS_FOR_SEMANTIC})",
            )

        # Step 2: 构建候选边界
        candidates = self._build_candidates(merged)
        if not candidates:
            return SemanticSplitResult(
                boundaries=[],
                model_used="none",
                total_candidates=0,
                decisions=[],
                latency_ms=(time.monotonic() - t0) * 1000,
                degraded=True,
                degrade_reason="no_candidates",
            )

        # Step 3: 批量 LLM 判定
        all_decisions: list[SemanticBoundaryDecision] = []
        degraded = False
        degrade_reason = ""

        for batch_start in range(0, len(candidates), self.batch_size):
            batch = candidates[batch_start : batch_start + self.batch_size]
            try:
                batch_decisions = asyncio.get_event_loop().run_until_complete(
                    asyncio.wait_for(
                        self._call_llm_batch(batch),
                        timeout=self.timeout_ms / 1000.0,
                    )
                )
                all_decisions.extend(batch_decisions)
            except asyncio.TimeoutError:
                logger.warning(
                    "【语义切分】LLM 批量调用超时 | batch_start=%d | timeout_ms=%d | 降级：整批标记为非边界",
                    batch_start, self.timeout_ms,
                )
                degraded = True
                degrade_reason = f"llm_timeout_at_batch_{batch_start}"
                # 超时降级：整批标记为非边界
                for c in batch:
                    all_decisions.append(SemanticBoundaryDecision(
                        boundary_id=c["boundary_id"],
                        is_semantic_boundary=False,
                        confidence=0.0,
                    ))
            except Exception as e:
                logger.warning(
                    "【语义切分】LLM 调用异常 | batch_start=%d | error=%s | 降级：整批标记为非边界",
                    batch_start, str(e)[:200],
                )
                degraded = True
                degrade_reason = f"llm_error_at_batch_{batch_start}: {str(e)[:100]}"
                for c in batch:
                    all_decisions.append(SemanticBoundaryDecision(
                        boundary_id=c["boundary_id"],
                        is_semantic_boundary=False,
                        confidence=0.0,
                    ))

        # Step 4: 收集语义边界位置
        # 按 boundary_id 排序以确保顺序
        all_decisions.sort(key=lambda d: d.boundary_id)
        boundaries = [
            d.boundary_id for d in all_decisions
            if d.is_semantic_boundary and d.confidence >= self._MIN_CONFIDENCE
        ]

        # 如果所有边界置信度都低于阈值，降级
        if not degraded and len(boundaries) == 0 and len(all_decisions) > 0:
            any_positive = any(d.is_semantic_boundary for d in all_decisions)
            if not any_positive:
                degraded = True
                degrade_reason = "all_boundaries_below_confidence"

        latency_ms = (time.monotonic() - t0) * 1000
        logger.info(
            "【语义切分】完成 | paragraphs=%d | candidates=%d | boundaries=%d | "
            "model=%s | latency=%.0fms | degraded=%s",
            len(paragraphs), len(candidates), len(boundaries),
            self.llm_model, latency_ms, degraded,
        )

        return SemanticSplitResult(
            boundaries=boundaries,
            model_used=self.llm_model,
            total_candidates=len(candidates),
            decisions=all_decisions,
            latency_ms=latency_ms,
            degraded=degraded,
            degrade_reason=degrade_reason,
        )

    # ── 内部方法 ──────────────────────────────────────────────

    def _merge_short_paragraphs(self, paragraphs: list[str]) -> list[str]:
        """合并超短段落到相邻段落，减少噪声候选边界。"""
        if len(paragraphs) <= 1:
            return paragraphs

        merged: list[str] = []
        buffer = ""

        for para in paragraphs:
            stripped = para.strip()
            if not stripped:
                continue

            if len(stripped) < self._MIN_PARA_CHARS and merged:
                # 合并到前一个段落
                merged[-1] = merged[-1] + "\n\n" + stripped
            elif buffer and len(buffer) < self._MIN_PARA_CHARS:
                buffer = buffer + "\n\n" + stripped
            else:
                if buffer:
                    merged.append(buffer)
                buffer = stripped

        if buffer:
            merged.append(buffer)

        # 最后一次合并检查
        if len(merged) >= 2 and len(merged[-1]) < self._MIN_PARA_CHARS:
            merged[-2] = merged[-2] + "\n\n" + merged[-1]
            merged.pop()

        return merged

    @staticmethod
    def _build_candidates(paragraphs: list[str]) -> list[dict]:
        """构建候选边界列表。

        每个候选边界包含前后各 1-3 段作为上下文，
        boundary_id 是边界之后的段落索引。
        """
        candidates: list[dict] = []
        n = len(paragraphs)
        if n < 2:
            return candidates

        for i in range(n - 1):
            # 上下文窗口：前 2 段 + 后 2 段
            ctx_before_start = max(0, i - 1)
            ctx_before = paragraphs[ctx_before_start : i + 1]
            ctx_after = paragraphs[i + 1 : min(n, i + 3)]

            # 截断过长的上下文段落（每段最多 300 字符用于 LLM 判断）
            before_text = "\n---\n".join(
                p[:300] + ("..." if len(p) > 300 else "") for p in ctx_before
            )
            after_text = "\n---\n".join(
                p[:300] + ("..." if len(p) > 300 else "") for p in ctx_after
            )

            candidates.append({
                "boundary_id": i,  # 在 paragraphs[i] 之后切分
                "before_snippet": before_text,
                "after_snippet": after_text,
                "before_last_100": paragraphs[i][-100:],
                "after_first_100": paragraphs[i + 1][:100],
            })

        return candidates

    async def _call_llm_batch(self, candidates: list[dict]) -> list[SemanticBoundaryDecision]:
        """调用 LLM 批量判定候选边界。

        使用 OpenAI 兼容的 chat completions API。
        """
        import aiohttp

        prompt = self._build_batch_prompt(candidates)

        headers = {"Content-Type": "application/json"}
        if self.llm_api_key:
            headers["Authorization"] = f"Bearer {self.llm_api_key}"

        payload = {
            "model": self.llm_model,
            "messages": [
                {"role": "user", "content": prompt},
            ],
            "max_tokens": 1024,
            "temperature": 0.0,
        }

        async with aiohttp.ClientSession() as session:
            async with session.post(
                self.llm_endpoint,
                headers=headers,
                json=payload,
                timeout=aiohttp.ClientTimeout(total=self.timeout_ms / 1000.0),
            ) as resp:
                if resp.status != 200:
                    body = await resp.text()
                    raise RuntimeError(f"LLM API error {resp.status}: {body[:500]}")

                result = await resp.json()

        # 解析 LLM 返回
        content = result.get("choices", [{}])[0].get("message", {}).get("content", "")
        return self._parse_batch_response(content, candidates)

    def _build_batch_prompt(self, candidates: list[dict]) -> str:
        """构建批量判定的 prompt。"""
        items = []
        for i, c in enumerate(candidates):
            items.append(
                f"### 候选边界 #{i}\n"
                f"**上文末尾**: {c['before_last_100']}\n"
                f"**下文开头**: {c['after_first_100']}\n"
            )

        items_text = "\n".join(items)

        return (
            "你是一个文档结构分析专家。你的任务是判断给定的候选边界是否是「语义边界」——"
            "即话题转换、章节切换、或语义上明显需要分开的位置。\n\n"
            "判断标准：\n"
            "1. 上文和下文讨论的是不同的主题/话题 → 是语义边界\n"
            "2. 上下文之间有明显的章节/段落过渡标记（如编号、标题） → 是语义边界\n"
            "3. 上下文在同一主题内连续叙述 → 不是语义边界\n"
            "4. 上下文是同一段落的延续（被截断的句子） → 不是语义边界\n\n"
            "请以 JSON 数组格式返回判定结果，每个元素包含：\n"
            '- boundary_id: 候选边界的编号（整数，对应上面 #N 中的 N）\n'
            '- is_semantic_boundary: true/false\n'
            '- confidence: 0.0-1.0 之间的置信度\n'
            '- reason: 简短的中文理由（不超过15字）\n\n'
            "只返回 JSON 数组，不要有任何其他文字。\n\n"
            f"{items_text}\n\n"
            "请返回 JSON 数组："
        )

    def _parse_batch_response(
        self, content: str, candidates: list[dict]
    ) -> list[SemanticBoundaryDecision]:
        """解析 LLM 返回的 JSON 数组。"""
        # 尝试提取 JSON 数组
        content = content.strip()
        # 移除可能的 markdown 代码块包裹
        if content.startswith("```"):
            lines = content.split("\n")
            content = "\n".join(lines[1:]) if len(lines) > 1 else content
            if content.endswith("```"):
                content = content[:-3]

        try:
            raw_decisions = json.loads(content)
            if not isinstance(raw_decisions, list):
                raise ValueError(f"Expected JSON array, got {type(raw_decisions)}")
        except (json.JSONDecodeError, ValueError) as e:
            logger.warning("【语义切分】LLM 返回格式错误，降级为非边界 | error=%s | content=%s",
                           str(e)[:200], content[:500])
            # 降级：所有候选标记为非边界
            return [
                SemanticBoundaryDecision(
                    boundary_id=c["boundary_id"],
                    is_semantic_boundary=False,
                    confidence=0.0,
                )
                for c in candidates
            ]

        # 映射回 boundary_id
        decisions: list[SemanticBoundaryDecision] = []
        id_to_candidate = {c["boundary_id"]: c for c in candidates}

        for item in raw_decisions:
            bid = item.get("boundary_id")
            if bid is None or bid not in id_to_candidate:
                continue
            decisions.append(SemanticBoundaryDecision(
                boundary_id=bid,
                is_semantic_boundary=bool(item.get("is_semantic_boundary", False)),
                confidence=float(item.get("confidence", 0.5)),
            ))

        # 补全缺失的候选（LLM 可能漏返回某些）
        returned_ids = {d.boundary_id for d in decisions}
        for c in candidates:
            if c["boundary_id"] not in returned_ids:
                decisions.append(SemanticBoundaryDecision(
                    boundary_id=c["boundary_id"],
                    is_semantic_boundary=False,
                    confidence=0.0,
                ))

        return decisions
