package com.airag.domain.review;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 上传预审扫描器单测（零 token 检测逻辑）。
 */
class DocumentPreScanServiceTest {

    private DocumentPreScanService service;

    @BeforeEach
    void setUp() {
        service = new DocumentPreScanService();
    }

    @Test
    @DisplayName("正常文档：CLEAN，无问题")
    void normalDocumentIsClean() {
        String text = "这是一份正常的技术文档，包含足够的有效内容。" +
            "第一段描述了系统设计目标与总体架构。\n" +
            "第二段说明了模块划分与职责边界。\n" +
            "第三段给出了关键流程与错误处理策略。";
        DocumentPreScanService.ScanResult r = service.scan("系统设计 v2.1", text.getBytes(StandardCharsets.UTF_8));
        assertEquals(ScanVerdict.CLEAN, r.verdict());
        assertEquals("[]", r.findingsJson());
    }

    @Test
    @DisplayName("乱码文档：DUPLICATE 硬卡，标记 garbled_text blocker")
    void garbledDocumentIsBlocked() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 100; i++) sb.append('\uFFFD');
        sb.append("少量正常文字内容用于凑够长度");
        DocumentPreScanService.ScanResult r = service.scan("损坏文档", sb.toString().getBytes(StandardCharsets.UTF_8));
        assertEquals(ScanVerdict.DUPLICATE, r.verdict());
        JSONArray findings = JSONUtil.parseArray(r.findingsJson());
        assertTrue(findings.stream().anyMatch(o ->
            "garbled_text".equals(((JSONObject) o).getStr("type"))));
    }

    @Test
    @DisplayName("空内容：空白文档标记低质 SUSPICIOUS（纯空白不构成乱码硬卡）")
    void emptyDocumentIsSuspicious() {
        DocumentPreScanService.ScanResult r = service.scan("空文档", new byte[0]);
        // 空字节数组跳过文本检测 → CLEAN（调用方通常会先拦空文件）
        assertEquals(ScanVerdict.CLEAN, r.verdict());
        DocumentPreScanService.ScanResult r2 = service.scan("空文档", "   \n\t".getBytes(StandardCharsets.UTF_8));
        assertEquals(ScanVerdict.SUSPICIOUS, r2.verdict());
        JSONArray findings = JSONUtil.parseArray(r2.findingsJson());
        assertTrue(findings.stream().anyMatch(o ->
            "too_short".equals(((JSONObject) o).getStr("type"))));
    }

    @Test
    @DisplayName("高度重复内容：SUSPICIOUS，不自动拒绝")
    void repetitiveDocumentIsSuspicious() {
        StringBuilder sb = new StringBuilder();
        String line = "这是完全重复的一行占位内容用于测试重复检测";
        for (int i = 0; i < 20; i++) sb.append(line).append("\n");
        DocumentPreScanService.ScanResult r = service.scan("重复文档", sb.toString().getBytes(StandardCharsets.UTF_8));
        assertEquals(ScanVerdict.SUSPICIOUS, r.verdict());
        JSONArray findings = JSONUtil.parseArray(r.findingsJson());
        assertTrue(findings.stream().anyMatch(o ->
            "repetitive_content".equals(((JSONObject) o).getStr("type"))));
    }

    @Test
    @DisplayName("过短内容：SUSPICIOUS")
    void tooShortDocumentIsSuspicious() {
        DocumentPreScanService.ScanResult r = service.scan("占位", "abc".getBytes(StandardCharsets.UTF_8));
        assertEquals(ScanVerdict.SUSPICIOUS, r.verdict());
    }

    @Test
    @DisplayName("L3 影子模式：命中高相似只加 warning，不产生 blocker、不改裁决（不阻断上传）")
    void l3SimilarityIsShadowOnly() {
        service.setL3Enabled(true);
        service.setSimilarityProbe((text, kbId, threshold, topK) -> {
            java.util.Map<String, Object> hit = new java.util.LinkedHashMap<>();
            hit.put("itemId", 7L);
            hit.put("title", "已有的相似制度文档");
            hit.put("score", 0.96);
            return java.util.List.of(hit);
        });
        String text = "这是一份正常的技术文档，包含足够的有效内容。" +
            "第一段描述了系统设计目标与总体架构。\n" +
            "第二段说明了模块划分与职责边界。\n" +
            "第三段给出了关键流程与错误处理策略。";
        DocumentPreScanService.ScanResult r =
            service.scan("系统设计 v2.1", text.getBytes(StandardCharsets.UTF_8), 1L);
        // 影子命中产生 SUSPICIOUS（提示确认卡），但绝不产生 blocker（不硬卡）
        assertEquals(ScanVerdict.SUSPICIOUS, r.verdict());
        JSONArray findings = JSONUtil.parseArray(r.findingsJson());
        boolean hasSimilarity = false;
        boolean hasBlocker = false;
        for (Object o : findings) {
            JSONObject finding = (JSONObject) o;
            if ("high_similarity".equals(finding.getStr("type"))) hasSimilarity = true;
            if ("blocker".equals(finding.getStr("severity"))) hasBlocker = true;
        }
        assertTrue(hasSimilarity, "应包含高相似 warning");
        assertFalse(hasBlocker, "影子模式不应产生 blocker");
    }

    @Test
    @DisplayName("L3 探针异常：fail-soft 跳过，不影响裁决")
    void l3ProbeFailureIsSoft() {
        service.setL3Enabled(true);
        service.setSimilarityProbe((text, kbId, threshold, topK) -> {
            throw new RuntimeException("python down");
        });
        String text = "这是一份正常的技术文档，包含足够的有效内容用于测试降级场景。" +
            "第一段描述系统设计目标与约束。\n" +
            "第二段说明模块划分与具体职责边界。\n" +
            "第三段给出关键流程与异常错误处理策略。";
        DocumentPreScanService.ScanResult r = service.scan("文档", text.getBytes(StandardCharsets.UTF_8), 1L);
        assertEquals(ScanVerdict.CLEAN, r.verdict());
    }

    @Test
    @DisplayName("版本解析：识别 v1.2.3 形式")
    void extractsVersion() {
        assertEquals("1.2.3", service.extractVersion("员工手册 v1.2.3"));
        assertEquals("2.0", service.extractVersion("制度文档 V2.0 版"));
        assertNull(service.extractVersion("无版本号文档"));
    }

    @Test
    @DisplayName("基础标题剥离版本号")
    void extractsBaseTitle() {
        assertEquals("员工手册", service.extractBaseTitle("员工手册 v1.2.3"));
        assertEquals("制度文档", service.extractBaseTitle("制度文档 V2.0 版"));
        assertNull(service.extractBaseTitle("无版本号文档"), "无明确版本不做版本比对");
    }

    @Test
    @DisplayName("标题内数字编号不误判为版本：E2E / ISO9001 / 随机串")
    void ignoresEmbeddedDigitsAsVersion() {
        // 回归：旧正则 v? 可选 + 纯数字匹配，会把 E2E→E E、abcd1234→abcd、ISO9001→ISO 误剥，
        // 导致 LIKE 预筛查不到库里的原始标题，版本比对失效。
        assertEquals("1.0", service.extractVersion("版本校验E2E-abcd1234 v1.0"));
        assertEquals("2.0", service.extractVersion("ISO9001 手册 v2.0"));
        assertEquals("版本校验E2E abcd1234", service.extractBaseTitle("版本校验E2E-abcd1234 v1.0"));
        assertEquals("ISO9001 手册", service.extractBaseTitle("ISO9001 手册 v2.0"));
    }

    @Test
    @DisplayName("版本比对：同库存在其他版本只加 warning，不产生 blocker、不硬卡")
    void otherVersionIsWarningOnly() {
        service.setVersionProbe((rawTitle, baseTitle, kbId) -> {
            java.util.Map<String, Object> hit = new java.util.LinkedHashMap<>();
            hit.put("itemId", 3L);
            hit.put("title", "员工手册 v1.0");
            hit.put("version", "1.0");
            return java.util.List.of(hit);
        });
        String text = "这是一份正常的技术文档，包含足够的有效内容。" +
            "第一段描述了系统设计目标与总体架构。\n" +
            "第二段说明了模块划分与职责边界。\n" +
            "第三段给出了关键流程与错误处理策略。";
        DocumentPreScanService.ScanResult r =
            service.scan("员工手册 v2.0", text.getBytes(StandardCharsets.UTF_8), 1L);
        assertEquals(ScanVerdict.SUSPICIOUS, r.verdict(), "命中版本问题走确认卡");
        JSONArray findings = JSONUtil.parseArray(r.findingsJson());
        boolean hasVersion = false;
        boolean hasBlocker = false;
        for (Object o : findings) {
            JSONObject f = (JSONObject) o;
            if ("other_version_exists".equals(f.getStr("type"))) hasVersion = true;
            if ("blocker".equals(f.getStr("severity"))) hasBlocker = true;
        }
        assertTrue(hasVersion, "应包含其他版本 warning");
        assertFalse(hasBlocker, "版本比对不应产生 blocker");
    }

    @Test
    @DisplayName("版本比对关闭时不查探针")
    void versionCheckDisabledSkipsProbe() {
        service.setVersionCheckEnabled(false);
        service.setVersionProbe((rawTitle, baseTitle, kbId) -> {
            throw new AssertionError("关闭时不应调用探针");
        });
        String text = "这是一份正常的技术文档，包含足够的有效内容用于测试关闭版本检测的场景。" +
            "第一段描述系统设计目标与总体架构。\n第二段说明模块划分。\n第三段给出关键流程。";
        DocumentPreScanService.ScanResult r =
            service.scan("员工手册 v2.0", text.getBytes(StandardCharsets.UTF_8), 1L);
        assertEquals(ScanVerdict.CLEAN, r.verdict());
    }

    @Test
    @DisplayName("版本比对探针异常：fail-soft 跳过，不影响裁决")
    void versionProbeFailureIsSoft() {
        service.setVersionProbe((rawTitle, baseTitle, kbId) -> { throw new RuntimeException("db down"); });
        String text = "这是一份正常的技术文档，包含足够的有效内容用于测试探针降级场景。" +
            "第一段描述系统设计目标与总体架构。\n第二段说明模块划分。\n第三段给出关键流程。";
        DocumentPreScanService.ScanResult r =
            service.scan("员工手册 v2.0", text.getBytes(StandardCharsets.UTF_8), 1L);
        assertEquals(ScanVerdict.CLEAN, r.verdict());
    }

    @Test
    @DisplayName("版本比对无 kbId 时跳过")
    void versionCheckSkipsWithoutKbId() {
        service.setVersionProbe((rawTitle, baseTitle, kbId) -> {
            throw new AssertionError("无 kbId 不应调用探针");
        });
        String text = "这是一份正常的技术文档，包含足够的有效内容用于测试无知识库ID场景。" +
            "第一段描述系统设计目标与总体架构。\n第二段说明模块划分。\n第三段给出关键流程。";
        DocumentPreScanService.ScanResult r =
            service.scan("员工手册 v2.0", text.getBytes(StandardCharsets.UTF_8));
        assertEquals(ScanVerdict.CLEAN, r.verdict());
    }
}
