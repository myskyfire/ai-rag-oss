"""内容安全扫描：PII / 凭据检测。

设计依据：`RAG企业级能力补齐实施方案拆解.md` 能力 5「PII / 凭据内容扫描」。

设计要点：
1. **只记类型与位置，不落原文**（方案验收标准 3）。审计记录里出现明文手机号/密钥，
   等于扫描器自己成了泄漏源。
2. **默认 warn 不 block**。历史文档批量重扫时若默认阻断，会把整库入库卡死。
3. **正则 + 校验位双重判断**，不只靠正则（方案验收标准 2）。身份证和手机号有天然
   格式约束，用校验位能砍掉大部分误报。
4. **扫描失败不影响入库**。与项目其他能力的 fail-open 原则一致：安全扫描挂了，
   降级到「没有这个能力」，而不是让文档进不来。

策略语义：
- `off`    : 不扫描
- `warn`   : 扫描并记录，入库继续（默认）
- `mask`   : 扫描并把命中片段替换为掩码后再入库
- `block`  : 命中高风险类型时抛异常，拒绝入库
"""

from __future__ import annotations

import logging
import re
from dataclasses import dataclass, field
from typing import Any

logger = logging.getLogger(__name__)


@dataclass(slots=True)
class SecurityFinding:
    """单条命中记录。**不含原文**，只有类型与位置。"""

    category: str       # pii / credential
    type: str           # id_card / phone / email / ak_sk / jwt / private_key / intranet_ip
    risk: str           # high / medium / low
    line: int           # 行号（1-based）
    offset: int         # 行内起始字符偏移
    length: int         # 命中长度（便于前端高亮，不暴露内容）

    def to_dict(self) -> dict[str, Any]:
        return {
            "category": self.category,
            "type": self.type,
            "risk": self.risk,
            "line": self.line,
            "offset": self.offset,
            "length": self.length,
        }


@dataclass(slots=True)
class ScanResult:
    """扫描结果汇总。"""

    action: str                                  # off / pass / warn / mask / block
    findings: list[SecurityFinding] = field(default_factory=list)
    masked_text: str | None = None               # 仅 action=mask 时有值
    blocked: bool = False

    @property
    def hit_count(self) -> int:
        return len(self.findings)

    def summary(self) -> dict[str, Any]:
        """回调/日志用的摘要。**不含原文**。"""
        by_type: dict[str, int] = {}
        high_risk = 0
        for finding in self.findings:
            by_type[finding.type] = by_type.get(finding.type, 0) + 1
            if finding.risk == "high":
                high_risk += 1
        return {
            "action": self.action,
            "hitCount": len(self.findings),
            "highRiskCount": high_risk,
            "byType": by_type,
            # 明细给前端展示风险提示，仍不含原文
            "findings": [f.to_dict() for f in self.findings[:200]],
            "truncated": len(self.findings) > 200,
        }


# ── 校验位实现 ────────────────────────────────────────────────────────────

_ID_CARD_WEIGHTS = (7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
_ID_CARD_CHECK = "10X98765432"


def _valid_id_card(candidate: str) -> bool:
    """校验 18 位身份证校验位。

    纯正则会把「18 位数字」全部当身份证，误报率极高。加校验位后只有真实
    格式合法的才命中——这是方案要求的「正则 + 校验位」。
    """
    if len(candidate) != 18:
        return False
    if not candidate[:17].isdigit():
        return False
    try:
        total = sum(int(candidate[i]) * _ID_CARD_WEIGHTS[i] for i in range(17))
    except (ValueError, IndexError):
        return False
    return _ID_CARD_CHECK[total % 11] == candidate[17].upper()


def _valid_phone(candidate: str) -> bool:
    """校验中国大陆手机号。

    规则：1 开头，第二位 3-9，共 11 位。这个约束足够严，无需额外校验位；
    但要把明显不是号段的排除（如 10000000000 这类）。
    """
    if len(candidate) != 11 or not candidate.isdigit():
        return False
    if candidate[0] != "1" or candidate[1] not in "3456789":
        return False
    # 排除全同数字与明显占位号
    if len(set(candidate)) == 1:
        return False
    return True


def _valid_luhn_like_ak(candidate: str) -> bool:
    """AK/SK 形态粗校验。

    AccessKey 没有统一校验位，改用「长度 + 字符集 + 含足够多字母数字混合」
    降低误报：纯小写单词、纯数字串都不算。要同时含大写与小写，或含数字与字母。
    """
    if len(candidate) < 16 or len(candidate) > 64:
        return False
    has_digit = any(c.isdigit() for c in candidate)
    has_alpha = any(c.isalpha() for c in candidate)
    if not (has_digit and has_alpha):
        return False
    # 全大写或全小写的长单词（如常量名）不算
    if candidate.isupper() or candidate.islower():
        # 允许「全大写+数字」的常见 AK 形态
        return has_digit and candidate.isupper()
    return True


# ── 规则表 ────────────────────────────────────────────────────────────────

@dataclass(slots=True)
class _Rule:
    type: str
    category: str
    risk: str
    pattern: re.Pattern[str]
    validator: Any = None
    mask: str = "[REDACTED]"


def _compile_rules() -> list[_Rule]:
    return [
        _Rule(
            type="private_key",
            category="credential",
            risk="high",
            # 私钥头是强特征，不需要校验
            pattern=re.compile(r"-----BEGIN\s+(?:RSA\s+|EC\s+|OPENSSH\s+|DSA\s+|PGP\s+)?PRIVATE KEY-----"),
            mask="[PRIVATE-KEY]",
        ),
        _Rule(
            type="jwt",
            category="credential",
            risk="high",
            # eyJ 是 {" 的 base64 开头，三段点分
            pattern=re.compile(r"\beyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\b"),
            mask="[JWT]",
        ),
        _Rule(
            type="ak_sk",
            category="credential",
            risk="high",
            # 形如 AKIDxxxx / AccessKeyId=xxxx / secret_key: xxxx
            pattern=re.compile(
                r"(?:AKID[A-Za-z0-9]{12,}|"
                r"(?:access[_-]?key(?:[_-]?id)?|secret[_-]?(?:access[_-]?)?key|"
                r"api[_-]?key|token)\s*[:=]\s*[\"']?([A-Za-z0-9/+_-]{16,64})[\"']?)",
                re.IGNORECASE,
            ),
            validator=lambda m: _valid_luhn_like_ak(m.group(1)) if m.lastindex else True,
            mask="[CREDENTIAL]",
        ),
        _Rule(
            type="id_card",
            category="pii",
            risk="high",
            pattern=re.compile(r"(?<![0-9])[1-9]\d{5}(?:19|20)\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])\d{3}[\dXx](?![0-9])"),
            validator=lambda m: _valid_id_card(m.group(0)),
            mask="[ID-CARD]",
        ),
        _Rule(
            type="phone",
            category="pii",
            risk="medium",
            pattern=re.compile(r"(?<![0-9])1[3-9]\d{9}(?![0-9])"),
            validator=lambda m: _valid_phone(m.group(0)),
            mask="[PHONE]",
        ),
        _Rule(
            type="intranet_ip",
            category="pii",
            risk="medium",
            # 只匹配内网段：10./172.16-31./192.168.
            pattern=re.compile(
                r"(?<![0-9.])(?:10\.\d{1,3}\.\d{1,3}\.\d{1,3}"
                r"|172\.(?:1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3}"
                r"|192\.168\.\d{1,3}\.\d{1,3})(?![0-9.])"
            ),
            mask="[INTRANET-IP]",
        ),
        _Rule(
            type="email",
            category="pii",
            risk="low",
            pattern=re.compile(r"\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b"),
            mask="[EMAIL]",
        ),
    ]


_RULES = _compile_rules()


# ── 扫描器 ────────────────────────────────────────────────────────────────

class ContentSecurityScanner:
    """正文内容安全扫描器。

    用法：``scanner.scan(text)`` 返回 :class:`ScanResult`；调用方按 ``result.action``
    决定是否继续入库、是否用 ``result.masked_text`` 替换正文。
    """

    def __init__(
        self,
        *,
        enabled: bool = False,
        mode: str = "warn",
        max_findings: int = 500,
    ) -> None:
        """
        :param enabled: 总开关，默认关闭
        :param mode: off / warn / mask / block
        :param max_findings: 单文档命中上限，防止超大文档拖慢扫描
        """
        self._enabled = enabled
        self._mode = (mode or "warn").strip().lower()
        if self._mode not in {"off", "warn", "mask", "block"}:
            # 配置写错不能导致入库被拒，回退 warn
            logger.warning("【内容安全】非法 mode=%s，回退 warn", mode)
            self._mode = "warn"
        self._max_findings = max(1, max_findings)

    @property
    def enabled(self) -> bool:
        return self._enabled and self._mode != "off"

    def scan(self, text: str) -> ScanResult:
        """扫描正文。

        :param text: 待扫描文本（通常是清洗后的正文）
        :return: 扫描结果；任何异常都降级为 pass，不阻断入库
        """
        if not self.enabled:
            return ScanResult(action="off")
        if not text:
            return ScanResult(action="pass")

        try:
            findings: list[SecurityFinding] = []
            masked_text = text
            # 先收集所有命中（按位置），再统一做掩码替换，避免边扫边改导致位置失效
            replacements: list[tuple[int, int, str]] = []

            for rule in _RULES:
                for match in rule.pattern.finditer(text):
                    if len(findings) >= self._max_findings:
                        break
                    if rule.validator is not None and not rule.validator(match):
                        continue
                    line, offset = self._locate(text, match.start())
                    findings.append(
                        SecurityFinding(
                            category=rule.category,
                            type=rule.type,
                            risk=rule.risk,
                            line=line,
                            offset=offset,
                            length=match.end() - match.start(),
                        )
                    )
                    replacements.append((match.start(), match.end(), rule.mask))
                if len(findings) >= self._max_findings:
                    logger.warning("【内容安全】命中数达到上限 %d，后续规则跳过", self._max_findings)
                    break

            if not findings:
                return ScanResult(action="pass")

            action = self._mode
            if action == "mask":
                masked_text = self._apply_mask(text, replacements)

            blocked = action == "block" and any(f.risk == "high" for f in findings)
            summary = {
                "hits": len(findings),
                "highRisk": sum(1 for f in findings if f.risk == "high"),
                "types": sorted({f.type for f in findings}),
            }
            if blocked:
                logger.warning("【内容安全】命中高风险内容，按 block 策略拒绝入库 | %s", summary)
            else:
                logger.info("【内容安全】扫描完成 | action=%s | %s", action, summary)

            return ScanResult(
                action="block" if blocked else action,
                findings=findings,
                masked_text=masked_text if action == "mask" else None,
                blocked=blocked,
            )
        except Exception as exc:  # noqa: BLE001 - 扫描失败必须放行
            logger.warning("【内容安全】扫描异常，降级放行 | err=%s", exc)
            return ScanResult(action="pass")

    @staticmethod
    def _locate(text: str, index: int) -> tuple[int, int]:
        """把绝对偏移换算成 (行号, 行内偏移)。"""
        line = text.count("\n", 0, index) + 1
        last_newline = text.rfind("\n", 0, index)
        offset = index - last_newline - 1 if last_newline >= 0 else index
        return line, offset

    @staticmethod
    def _apply_mask(text: str, replacements: list[tuple[int, int, str]]) -> str:
        """按位置倒序替换，避免前面的替换影响后面的偏移。"""
        if not replacements:
            return text
        result = text
        for start, end, mask in sorted(replacements, key=lambda item: item[0], reverse=True):
            result = result[:start] + mask + result[end:]
        return result
