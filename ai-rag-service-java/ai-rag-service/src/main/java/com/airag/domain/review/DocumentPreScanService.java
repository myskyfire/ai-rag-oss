package com.airag.domain.review;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 上传预审扫描器（V2 审批与入库解耦，阶段三零 token 部分）。
 *
 * <p>在入库前对文档做低成本质量扫描，产出 {@link ScanResult}（裁决 + 问题清单）。
 * 本服务只做零 token 的确定性/启发式检测：</p>
 * <ul>
 *   <li>乱码 / 格式损坏：替换字符占比、控制字符、解码失败；</li>
 *   <li>内容低质：过短、重复行占比过高、有效文本密度过低；</li>
 *   <li>版本比对：标题含明确版本（如 v1.2）且同库存在同名其他版本时，提示用户确认（warning，不硬卡）。</li>
 * </ul>
 *
 * <p>100% 重复（contentHash）由上传入口的幂等检测负责，不在本服务内。
 * 向量相似度（L3）走影子模式，后续接入，本服务预留 findings 结构。</p>
 *
 * <p>原则：确定性信号（乱码/损坏）可判 DUPLICATE 硬卡；启发式信号（低质/版本）
 * 只标 SUSPICIOUS，绝不自动拒绝——最终由上传者确认或审批人判断。</p>
 */
@Service
public class DocumentPreScanService {

    private static final Logger LOGGER = LoggerFactory.getLogger(DocumentPreScanService.class);

    /** 乱码替换字符 U+FFFD。 */
    private static final char REPLACEMENT_CHAR = '\uFFFD';
    /**
     * 版本号正则：仅认「显式 v/version 前缀 + 数字」或「独立的小数点版本」。
     * 刻意不匹配裸数字编号，避免误伤标题中的 E2E / ISO9001 / abcd1234 等字符。
     * group1 = 带 v/version 前缀的版本；group2 = 独立小数点版本。
     */
    private static final Pattern VERSION_PATTERN =
        Pattern.compile("(?:v|version)\\s*(\\d+(?:\\.\\d+)*)\\s*版?|(?<![\\w.])(\\d+(?:\\.\\d+){1,3})\\s*版?(?![\\w.])",
            Pattern.CASE_INSENSITIVE);

    private static final int MIN_MEANINGFUL_CHARS = 20;
    private static final double REPLACEMENT_RATIO_LIMIT = 0.05;
    private static final double DUP_LINE_RATIO_LIMIT = 0.7;
    private static final String SCAN_VERSION = "v1";

    /** L3 影子模式默认阈值：仅报告高相似，不参与裁决。 */
    private static final double L3_DEFAULT_THRESHOLD = 0.92;
    private static final int L3_DEFAULT_TOP_K = 3;

    /**
     * L3 相似度探针（可选）。影子模式：命中只产出 finding、绝不产生 blocker。
     * 由应用层注入，签名：(文本, kbId, 阈值, topK) → 命中列表（itemId/title/score）。
     */
    public interface SimilarityProbe {
        List<Map<String, Object>> findSimilar(String text, Long kbId, double threshold, int topK);
    }

    /**
     * 版本比对探针（可选）。查询同库「去掉版本号后标题相同、但版本号不同」的其他文档。
     * 签名：(基础标题, kbId) → 命中列表（title/version/itemId）。命中只产出 warning，不硬卡。
     */
    public interface VersionProbe {
        List<Map<String, Object>> findOtherVersions(String rawTitle, String baseTitle, Long kbId);
    }

    private SimilarityProbe similarityProbe;
    private boolean l3Enabled = false;
    private VersionProbe versionProbe;
    private boolean versionCheckEnabled = true;

    @org.springframework.beans.factory.annotation.Value("${rag.prescan.l3-similarity-enabled:false}")
    public void setL3Enabled(boolean l3Enabled) { this.l3Enabled = l3Enabled; }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSimilarityProbe(SimilarityProbe similarityProbe) { this.similarityProbe = similarityProbe; }

    @org.springframework.beans.factory.annotation.Value("${rag.prescan.version-check-enabled:true}")
    public void setVersionCheckEnabled(boolean versionCheckEnabled) { this.versionCheckEnabled = versionCheckEnabled; }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setVersionProbe(VersionProbe versionProbe) { this.versionProbe = versionProbe; }

    /** 扫描结果：裁决 + 问题清单 + 扫描器版本。 */
    public record ScanResult(ScanVerdict verdict, String findingsJson, String scanVersion) {
        public static ScanResult clean() {
            return new ScanResult(ScanVerdict.CLEAN, "[]", SCAN_VERSION);
        }
    }

    /** 单条问题。 */
    public record Finding(String type, String severity, String message, String relatedTitle, Double score) {}

    /**
     * 对上传文档做零 token 预审。
     *
     * @param title     文档标题（用于版本解析）
     * @param rawBytes  原始文件字节；不可读/二进制格式传 null 则跳过文本类检测
     */
    public ScanResult scan(String title, byte[] rawBytes) {
        return scan(title, rawBytes, null);
    }

    /**
     * 对上传文档做零 token 预审（可选叠加 L3 影子相似度）。
     *
     * @param kbId 知识库 ID；为 null 或 L3 关闭时跳过相似度检测
     */
    public ScanResult scan(String title, byte[] rawBytes, Long kbId) {
        List<Finding> findings = new ArrayList<>();

        // 1. 版本解析（信息项，供上层与已有文档比对，本身不构成风险）
        String version = extractVersion(title);

        // 2. 乱码 / 格式损坏检测
        String text = null;
        if (rawBytes != null && rawBytes.length > 0) {
            text = new String(rawBytes, StandardCharsets.UTF_8);
            detectCorruption(text, findings);
            detectLowQuality(text, findings);
        }

        // 3. L3 影子相似度（默认关；命中只加 warning finding，绝不阻断）
        if (l3Enabled && similarityProbe != null && kbId != null && text != null && !text.isBlank()) {
            detectSimilarity(text, kbId, findings);
        }

        // 4. 版本比对（默认开；标题有明确版本且同库存在其他版本时提示确认，绝不阻断）
        if (versionCheckEnabled && versionProbe != null && kbId != null && version != null) {
            detectOtherVersions(title, version, kbId, findings);
        }

        if (findings.isEmpty()) {
            return ScanResult.clean();
        }

        boolean hasBlocking = findings.stream()
            .anyMatch(f -> "blocker".equals(f.severity()));
        ScanVerdict verdict = hasBlocking ? ScanVerdict.DUPLICATE : ScanVerdict.SUSPICIOUS;
        return new ScanResult(verdict, toJson(findings), SCAN_VERSION);
    }

    /** 从标题解析版本号，解析不到返回 null。 */
    public String extractVersion(String title) {
        if (title == null || title.isBlank()) {
            return null;
        }
        Matcher m = VERSION_PATTERN.matcher(title);
        // 取最后一组匹配；group1=显式 v/version 前缀版本，group2=独立小数点版本
        String found = null;
        while (m.find()) {
            String candidate = (m.group(1) != null) ? m.group(1) : m.group(2);
            if (candidate != null) {
                found = candidate;
            }
        }
        return found;
    }

    /**
     * 从标题剥离版本号与常见修饰，得到用于同库比对的「基础标题」。
     * 例：「员工手册 v1.2.3」→「员工手册」；「制度文档 V2.0 版」→「制度文档」。
     * 无版本号时返回 null（不做版本比对），避免把普通标题当版本族误报。
     */
    public String extractBaseTitle(String title) {
        if (title == null || title.isBlank()) {
            return null;
        }
        if (extractVersion(title) == null) {
            return null;
        }
        String base = VERSION_PATTERN.matcher(title).replaceAll(" ")
            .replaceAll("[\\s\\-_()（）\\[\\]【】]+", " ").trim();
        return base.isBlank() ? null : base;
    }

    /**
     * 版本比对检测：同库存在「基础标题相同、版本号不同」的其他文档时，只追加 warning finding，
     * 提示用户确认当前是否为最新版本；不改变裁决（不产生 blocker）。
     * 探针异常时静默跳过（fail-soft），绝不影响上传。
     */
    private void detectOtherVersions(String title, String version, Long kbId, List<Finding> findings) {
        String baseTitle = extractBaseTitle(title);
        if (baseTitle == null) {
            return;
        }
        try {
            List<Map<String, Object>> others = versionProbe.findOtherVersions(title, baseTitle, kbId);
            if (others == null || others.isEmpty()) {
                return;
            }
            // 只提示一次，附带最多 3 个其他版本标题，避免刷屏
            List<String> titles = new ArrayList<>();
            for (Map<String, Object> m : others) {
                Object t = m.get("title");
                if (t != null && titles.size() < 3) {
                    titles.add(String.valueOf(t));
                }
            }
            String sample = String.join("、", titles);
            findings.add(new Finding("other_version_exists", "warning",
                String.format("知识库中已存在同名文档的其他版本（当前为 v%s，另有：%s），请确认上传的是否为最新版本",
                    version, sample.isEmpty() ? "见文档列表" : sample),
                sample.isEmpty() ? null : sample, null));
        } catch (RuntimeException e) {
            LOGGER.warn("【版本比对】探针调用失败，跳过版本检测 | kbId={} | baseTitle={} | reason={}",
                kbId, baseTitle, e.getMessage());
        }
    }

    private void detectCorruption(String text, List<Finding> findings) {
        if (text.isEmpty()) {
            findings.add(new Finding("empty_content", "blocker", "文档内容为空或无法解码", null, null));
            return;
        }
        int replacementCount = 0;
        int controlCount = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == REPLACEMENT_CHAR) replacementCount++;
            else if (Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t') controlCount++;
        }
        double replacementRatio = (double) replacementCount / text.length();
        if (replacementRatio > REPLACEMENT_RATIO_LIMIT) {
            findings.add(new Finding("garbled_text", "blocker",
                String.format("检测到大量乱码字符（占比 %.1f%%），文档可能编码损坏", replacementRatio * 100),
                null, replacementRatio));
        } else if (controlCount > text.length() * 0.1) {
            findings.add(new Finding("control_chars", "warning",
                "检测到异常控制字符，文档格式可能有问题", null, (double) controlCount / text.length()));
        }
    }

    private void detectLowQuality(String text, List<Finding> findings) {
        String normalized = text.replaceAll("\\s+", "");
        if (normalized.length() < MIN_MEANINGFUL_CHARS) {
            findings.add(new Finding("too_short", "warning",
                String.format("有效内容过短（%d 字），可能是空模板或占位文档", normalized.length()), null, null));
            return;
        }
        String[] lines = text.split("\\r?\\n");
        Map<String, Integer> lineCounts = new LinkedHashMap<>();
        int nonBlank = 0;
        for (String line : lines) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            nonBlank++;
            lineCounts.merge(t, 1, Integer::sum);
        }
        if (nonBlank > 0) {
            int maxDuplicate = lineCounts.values().stream().mapToInt(Integer::intValue).max().orElse(0);
            double dupRatio = (double) maxDuplicate / nonBlank;
            if (dupRatio > DUP_LINE_RATIO_LIMIT) {
                findings.add(new Finding("repetitive_content", "warning",
                    String.format("内容高度重复（单条重复占比 %.1f%%），疑似低质或占位文档", dupRatio * 100),
                    null, dupRatio));
            }
        }
    }

    /**
     * L3 影子相似度检测：只追加 warning 级 finding，不改变裁决（不产生 blocker）。
     * 探针异常时静默跳过（影子模式 fail-soft），绝不影响上传。
     */
    private void detectSimilarity(String text, Long kbId, List<Finding> findings) {
        try {
            List<Map<String, Object>> matches = similarityProbe.findSimilar(
                text, kbId, L3_DEFAULT_THRESHOLD, L3_DEFAULT_TOP_K);
            if (matches == null || matches.isEmpty()) {
                return;
            }
            for (Map<String, Object> m : matches) {
                Object title = m.get("title");
                Object score = m.get("score");
                Double s = score instanceof Number ? ((Number) score).doubleValue() : null;
                findings.add(new Finding("high_similarity", "warning",
                    String.format("与已有文档《%s》高度相似（相似度 %s），请确认是否重复提交",
                        title == null ? "未知" : title,
                        s == null ? "未知" : String.format("%.2f", s)),
                    title == null ? null : String.valueOf(title), s));
            }
        } catch (RuntimeException e) {
            LOGGER.warn("【L3影子比对】探针调用失败，跳过相似度检测 | kbId={} | reason={}",
                kbId, e.getMessage());
        }
    }

    private String toJson(List<Finding> findings) {
        JSONArray arr = new JSONArray();
        for (Finding f : findings) {
            JSONObject obj = new JSONObject();
            obj.set("type", f.type());
            obj.set("severity", f.severity());
            obj.set("message", f.message());
            if (f.relatedTitle() != null) obj.set("relatedTitle", f.relatedTitle());
            if (f.score() != null) obj.set("score", f.score());
            arr.add(obj);
        }
        return arr.toString();
    }
}
