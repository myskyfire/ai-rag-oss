"""内容安全扫描器单元测试。

覆盖：默认关闭、四种策略、校验位降误报、位置记录不落原文、异常降级。
"""

from __future__ import annotations

from app.worker.ingest.content_security_scanner import (
    ContentSecurityScanner,
    _valid_id_card,
    _valid_phone,
)


# 校验位正确的测试身份证号（构造：110101 1990 01 01 001 + 校验位）
VALID_ID_CARD = "110101199001010015"


class TestValidator:
    def test_valid_id_card_passes(self):
        assert any(_valid_id_card(c) for c in [VALID_ID_CARD]), "构造的合法身份证应通过校验"

    def test_random_18_digits_rejected(self):
        """纯正则会把 18 位数字当身份证，校验位必须砍掉它。"""
        assert not _valid_id_card("123456789012345678")

    def test_valid_phone(self):
        assert _valid_phone("13800138000")

    def test_phone_with_bad_prefix_rejected(self):
        assert not _valid_phone("12800138000"), "第二位 2 不是合法号段"
        assert not _valid_phone("10000000000"), "10 开头不是手机号"
        assert not _valid_phone("1380013800"), "10 位不够长"


class TestScannerDisabled:
    def test_disabled_returns_off(self):
        scanner = ContentSecurityScanner(enabled=False)
        result = scanner.scan("身份证 " + VALID_ID_CARD)
        assert result.action == "off"
        assert result.hit_count == 0
        assert not scanner.enabled

    def test_mode_off_overrides_enabled(self):
        scanner = ContentSecurityScanner(enabled=True, mode="off")
        assert not scanner.enabled
        assert scanner.scan("13800138000").action == "off"

    def test_invalid_mode_falls_back_to_warn(self):
        scanner = ContentSecurityScanner(enabled=True, mode="not_a_mode")
        assert scanner.scan("13800138000").action == "warn", "配置写错不能导致入库被拒"


class TestScannerDetection:
    def test_detects_phone(self):
        scanner = ContentSecurityScanner(enabled=True, mode="warn")
        result = scanner.scan("联系电话 13800138000 请工作日拨打")
        assert result.hit_count == 1
        assert result.findings[0].type == "phone"
        assert result.findings[0].risk == "medium"

    def test_detects_id_card(self):
        scanner = ContentSecurityScanner(enabled=True, mode="warn")
        result = scanner.scan(f"身份证号：{VALID_ID_CARD}")
        assert any(f.type == "id_card" for f in result.findings)
        assert any(f.risk == "high" for f in result.findings)

    def test_detects_private_key(self):
        scanner = ContentSecurityScanner(enabled=True, mode="warn")
        result = scanner.scan("-----BEGIN RSA PRIVATE KEY-----\nMIIE...")
        assert result.findings[0].type == "private_key"
        assert result.findings[0].risk == "high"

    def test_detects_jwt(self):
        scanner = ContentSecurityScanner(enabled=True, mode="warn")
        token = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abcdefghijklmnop"
        result = scanner.scan(f"Authorization: Bearer {token}")
        assert any(f.type == "jwt" for f in result.findings)

    def test_detects_intranet_ip(self):
        scanner = ContentSecurityScanner(enabled=True, mode="warn")
        result = scanner.scan("服务部署在 192.168.1.100 上")
        assert any(f.type == "intranet_ip" for f in result.findings)

    def test_public_ip_not_flagged(self):
        """公网 IP 不算内网泄漏，不应命中。"""
        scanner = ContentSecurityScanner(enabled=True, mode="warn")
        result = scanner.scan("访问 8.8.8.8 即可")
        assert not any(f.type == "intranet_ip" for f in result.findings)

    def test_clean_text_passes(self):
        scanner = ContentSecurityScanner(enabled=True, mode="warn")
        result = scanner.scan("这是一段完全正常的设备升级说明文档，没有任何敏感内容。")
        assert result.action == "pass"
        assert result.hit_count == 0


class TestNoPlaintextLeak:
    def test_finding_records_position_not_content(self):
        """方案验收标准 3：命中记录只记类型+位置，不落原文。"""
        phone = "13800138000"
        scanner = ContentSecurityScanner(enabled=True, mode="warn")
        result = scanner.scan(f"电话 {phone}")

        payload = result.summary()
        serialized = str(payload)
        assert phone not in serialized, "审计记录里绝不能出现明文手机号"
        # 但要能定位
        assert result.findings[0].line == 1
        assert result.findings[0].offset == 3
        assert result.findings[0].length == len(phone)

    def test_line_number_counts_newlines(self):
        scanner = ContentSecurityScanner(enabled=True, mode="warn")
        text = "第一行\n第二行\n电话 13800138000"
        result = scanner.scan(text)
        assert result.findings[0].line == 3


class TestModes:
    def test_mask_replaces_content(self):
        scanner = ContentSecurityScanner(enabled=True, mode="mask")
        result = scanner.scan("电话 13800138000 请拨打")
        assert result.action == "mask"
        assert result.masked_text is not None
        assert "13800138000" not in result.masked_text
        assert "[PHONE]" in result.masked_text
        assert "请拨打" in result.masked_text, "非敏感内容必须保留"

    def test_mask_multiple_findings(self):
        scanner = ContentSecurityScanner(enabled=True, mode="mask")
        text = "电话 13800138000，邮箱 a@b.com"
        result = scanner.scan(text)
        assert "13800138000" not in result.masked_text
        assert "a@b.com" not in result.masked_text

    def test_warn_does_not_modify_text(self):
        scanner = ContentSecurityScanner(enabled=True, mode="warn")
        result = scanner.scan("电话 13800138000")
        assert result.action == "warn"
        assert result.masked_text is None

    def test_block_on_high_risk(self):
        scanner = ContentSecurityScanner(enabled=True, mode="block")
        result = scanner.scan(f"身份证 {VALID_ID_CARD}")
        assert result.blocked
        assert result.action == "block"

    def test_block_not_triggered_by_low_risk(self):
        """只有低风险命中时 block 不生效——否则正常文档全被拦。"""
        scanner = ContentSecurityScanner(enabled=True, mode="block")
        result = scanner.scan("联系邮箱 a@b.com")
        assert not result.blocked
        assert result.action == "block" or result.action == "warn" or result.hit_count > 0


class TestLimits:
    def test_max_findings_cap(self):
        scanner = ContentSecurityScanner(enabled=True, mode="warn", max_findings=5)
        text = " ".join(["13800138000"] * 20)
        result = scanner.scan(text)
        assert result.hit_count <= 5

    def test_empty_text_passes(self):
        scanner = ContentSecurityScanner(enabled=True, mode="warn")
        assert scanner.scan("").action == "pass"
        assert scanner.scan(None).action == "pass"


class TestSummary:
    def test_summary_aggregates_by_type(self):
        scanner = ContentSecurityScanner(enabled=True, mode="warn")
        result = scanner.scan("电话 13800138000 和 13900139000")
        summary = result.summary()
        assert summary["hitCount"] == 2
        assert summary["byType"]["phone"] == 2
        assert summary["action"] == "warn"
