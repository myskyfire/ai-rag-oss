package com.airag.domain.search.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 答案输出脱敏单元测试。覆盖校验位去误报、warn/mask 两模式、开关、流式跨 chunk 场景。
 */
class OutputDesensitizerTest {

    private OutputDesensitizer desensitizer(boolean enabled, String mode) {
        OutputDesensitizationProperties props = new OutputDesensitizationProperties();
        props.setEnabled(enabled);
        props.setMode(mode);
        return new OutputDesensitizer(props);
    }

    @Test
    void warn模式记录但不改写正文() {
        OutputDesensitizer d = desensitizer(true, "warn");
        String answer = "请联系 13812345678 或发送邮件到 zhang@example.com";
        assertEquals(answer, d.apply(answer));
    }

    @Test
    void mask模式打码手机号邮箱身份证() {
        OutputDesensitizer d = desensitizer(true, "mask");
        String answer = "手机 13812345678，邮箱 zhang@example.com，身份证 110101199003078128，内网 192.168.1.10";
        String out = d.apply(answer);
        assertFalse(out.contains("13812345678"));
        assertFalse(out.contains("zhang@example.com"));
        assertFalse(out.contains("110101199003078128"));
        assertFalse(out.contains("192.168.1.10"));
        assertTrue(out.contains("[PHONE]"));
        assertTrue(out.contains("[EMAIL]"));
        assertTrue(out.contains("[ID-CARD]"));
        assertTrue(out.contains("[INTRANET-IP]"));
    }

    @Test
    void 校验位错误的18位数字不误报为身份证() {
        OutputDesensitizer d = desensitizer(true, "mask");
        // 与合法号仅末位不同，校验位不成立，应保持原样
        String bad = "110101199003078129";
        String out = d.apply("编号 " + bad + " 有效");
        assertTrue(out.contains(bad));
        assertFalse(out.contains("[ID-CARD]"));
    }

    @Test
    void 末位X的合法身份证也打码() {
        OutputDesensitizer d = desensitizer(true, "mask");
        String out = d.apply("身份证 11010519491231002X 登记");
        assertTrue(out.contains("[ID-CARD]"));
        assertFalse(out.contains("11010519491231002X"));
    }

    @Test
    void 非手机号段与全同数字不误报() {
        OutputDesensitizer d = desensitizer(true, "mask");
        String out = d.apply("号码 12812345678 和 11111111111 均非手机号");
        assertTrue(out.contains("12812345678"));
        assertTrue(out.contains("11111111111"));
    }

    @Test
    void 开关关闭时原样透传() {
        OutputDesensitizer d = desensitizer(false, "mask");
        String answer = "手机 13812345678";
        assertEquals(answer, d.apply(answer));
    }

    @Test
    void null与空串透传() {
        OutputDesensitizer d = desensitizer(true, "mask");
        assertEquals(null, d.apply(null));
        assertEquals("", d.apply(""));
    }

    @Test
    void 凭据形态打码() {
        OutputDesensitizer d = desensitizer(true, "mask");
        String out = d.apply("api_key = AKIAIOSFODNN7EXAMPLE1234 请勿外泄");
        assertTrue(out.contains("[CREDENTIAL]"));
        assertFalse(out.contains("AKIAIOSFODNN7EXAMPLE1234"));
    }

    @Test
    void 流式跨chunk拆分的手机号被正确打码() {
        OutputDesensitizer d = desensitizer(true, "mask");
        OutputDesensitizer.StreamMasker masker = d.newStreamMasker();
        StringBuilder collected = new StringBuilder();
        collected.append(masker.push("请拨打 138"));
        collected.append(masker.push("1234"));
        collected.append(masker.push("5678 咨询"));
        collected.append(masker.push("业务"));
        collected.append(masker.finish());
        String out = collected.toString();
        assertFalse(out.contains("13812345678"), "跨 chunk 手机号应被打码: " + out);
        assertTrue(out.contains("[PHONE]"));
        assertTrue(out.contains("请拨打"));
        assertTrue(out.contains("业务"));
    }

    @Test
    void 流式warn模式不改正文() {
        OutputDesensitizer d = desensitizer(true, "warn");
        OutputDesensitizer.StreamMasker masker = d.newStreamMasker();
        StringBuilder collected = new StringBuilder();
        collected.append(masker.push("手机 138"));
        collected.append(masker.push("12345678"));
        collected.append(masker.finish());
        assertEquals("手机 13812345678", collected.toString());
    }

    @Test
    void 流式开关关闭时逐chunk透传() {
        OutputDesensitizer d = desensitizer(false, "mask");
        OutputDesensitizer.StreamMasker masker = d.newStreamMasker();
        assertEquals("138", masker.push("138"));
        assertEquals("12345678", masker.push("12345678"));
    }
}
