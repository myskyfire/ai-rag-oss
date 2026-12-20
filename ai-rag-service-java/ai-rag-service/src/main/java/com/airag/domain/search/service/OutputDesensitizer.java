package com.airag.domain.search.service;

import com.airag.domain.search.service.OutputDesensitizationProperties;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 答案输出脱敏器。
 *
 * <p>与 Python 侧 {@code ContentSecurityScanner} 同规则口径：身份证走 GB11643 校验位、
 * 手机号走号段校验，凭据类走形态 + 字符集校验，避免纯正则的高误报。默认 {@code warn}
 * 只记录命中类型与数量、<strong>不改写正文、日志不落原文</strong>；切到 {@code mask}
 * 后把命中片段替换为占位符再返回。</p>
 *
 * <p>遵循 Fail-open：扫描异常时返回原文，绝不因脱敏失败阻断问答。适用于三条答案出口
 * （非流式 ask、SSE 流式 askStream、FAQ 直答）；流式场景用尾缓冲保证跨 chunk 的
 * PII 不被拆断后漏脱敏。</p>
 *
 * @author RAG Team
 * @since 2026-12-18
 */
@Component
public class OutputDesensitizer {

    private static final Logger LOGGER = LoggerFactory.getLogger(OutputDesensitizer.class);

    /** 流式尾缓冲长度：留足最长规则长度，保证跨 chunk 的命中不会被切断后漏脱。 */
    private static final int STREAM_TAIL = 96;

    private final OutputDesensitizationProperties properties;

    public OutputDesensitizer(OutputDesensitizationProperties properties) {
        this.properties = properties == null ? new OutputDesensitizationProperties() : properties;
    }

    private static final int[] ID_WEIGHTS = {7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2};
    private static final String ID_CHECK = "10X98765432";

    /** 单条 PII / 凭据识别规则。 */
    private record Rule(String type, String risk, Pattern pattern, Predicate<Matcher> validator, String mask) {
    }

    private static final List<Rule> RULES = List.of(
        new Rule("private_key", "high",
            Pattern.compile("-----BEGIN\\s+(?:RSA\\s+|EC\\s+|OPENSSH\\s+|DSA\\s+|PGP\\s+)?PRIVATE KEY-----"),
            m -> true, "[PRIVATE-KEY]"),
        new Rule("jwt", "high",
            Pattern.compile("\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\b"),
            m -> true, "[JWT]"),
        new Rule("ak_sk", "high",
            Pattern.compile("(?:AKID[A-Za-z0-9]{12,}|(?:access[_-]?key(?:[_-]?id)?|secret[_-]?(?:access[_-]?)?key|api[_-]?key|token)\\s*[:=]\\s*[\"']?([A-Za-z0-9/+_-]{16,64})[\"']?)",
                Pattern.CASE_INSENSITIVE),
            m -> m.groupCount() >= 1 && m.group(1) != null && validCredential(m.group(1)), "[CREDENTIAL]"),
        new Rule("id_card", "high",
            Pattern.compile("(?<![0-9])[1-9]\\d{5}(?:19|20)\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])\\d{3}[\\dXx](?![0-9])"),
            m -> validIdCard(m.group()), "[ID-CARD]"),
        new Rule("phone", "medium",
            Pattern.compile("(?<![0-9])1[3-9]\\d{9}(?![0-9])"),
            m -> validPhone(m.group()), "[PHONE]"),
        new Rule("intranet_ip", "medium",
            Pattern.compile("(?<![0-9.])(?:10\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}|172\\.(?:1[6-9]|2\\d|3[01])\\.\\d{1,3}\\.\\d{1,3}|192\\.168\\.\\d{1,3}\\.\\d{1,3})(?![0-9.])"),
            m -> true, "[INTRANET-IP]"),
        new Rule("email", "low",
            Pattern.compile("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b"),
            m -> true, "[EMAIL]")
    );

    /** 扫描命中记录，只含类型与位置，不含原文。 */
    private record Hit(String type, String risk, int start, int end, String mask) {
    }

    /** 扫描结果：命中明细、是否改写、改写后的文本。 */
    private record ScanResult(List<Hit> hits, boolean maskApplied, String text) {
    }

    /** 校验 18 位身份证校验位（GB11643 加权），砍掉纯正则的误报。 */
    private static boolean validIdCard(String candidate) {
        if (candidate.length() != 18 || !candidate.substring(0, 17).chars().allMatch(Character::isDigit)) {
            return false;
        }
        int total = 0;
        for (int i = 0; i < 17; i++) {
            total += (candidate.charAt(i) - '0') * ID_WEIGHTS[i];
        }
        return ID_CHECK.charAt(total % 11) == Character.toUpperCase(candidate.charAt(17));
    }

    /** 校验中国大陆手机号：1 开头、第二位 3-9、排除全同数字。 */
    private static boolean validPhone(String candidate) {
        if (candidate.length() != 11 || !candidate.chars().allMatch(Character::isDigit)) {
            return false;
        }
        if (candidate.charAt(0) != '1' || "3456789".indexOf(candidate.charAt(1)) < 0) {
            return false;
        }
        return candidate.chars().distinct().count() > 1;
    }

    /** 凭据形态粗校验：16-64 位、同时含字母与数字，降低常量名/纯数字误报。 */
    private static boolean validCredential(String candidate) {
        if (candidate.length() < 16 || candidate.length() > 64) {
            return false;
        }
        boolean digit = false;
        boolean alpha = false;
        for (char c : candidate.toCharArray()) {
            digit |= Character.isDigit(c);
            alpha |= Character.isLetter(c);
        }
        return digit && alpha;
    }

    /** 扫描文本并返回命中；命中按位置收集，改写时倒序替换避免偏移失效。 */
    private ScanResult scan(String text) {
        List<Hit> hits = new ArrayList<>();
        for (Rule rule : RULES) {
            Matcher matcher = rule.pattern().matcher(text);
            while (matcher.find()) {
                if (rule.validator() != null && !rule.validator().test(matcher)) {
                    continue;
                }
                hits.add(new Hit(rule.type(), rule.risk(), matcher.start(), matcher.end(), rule.mask()));
            }
        }
        return new ScanResult(hits, false, text);
    }

    /** 按位置倒序把命中片段替换为掩码占位符。 */
    private static String applyMask(String text, List<Hit> hits) {
        String result = text;
        List<Hit> ordered = new ArrayList<>(hits);
        ordered.sort((a, b) -> Integer.compare(b.start(), a.start()));
        for (Hit hit : ordered) {
            result = result.substring(0, hit.start()) + hit.mask() + result.substring(hit.end());
        }
        return result;
    }

    /** 按类型聚合命中数量，用于日志（不含原文）。 */
    private static Map<String, Integer> summary(List<Hit> hits) {
        Map<String, Integer> byType = new LinkedHashMap<>();
        for (Hit hit : hits) {
            byType.merge(hit.type(), 1, Integer::sum);
        }
        return byType;
    }

    /**
     * 处理一条完整答案。默认 warn 只记录命中不改正文；mask 模式返回打码后的答案。
     *
     * @param answer 原始答案，可为 null
     * @return 处理后的答案（Fail-open：异常或关闭时返回原文）
     */
    public String apply(String answer) {
        if (!properties.isEnabled() || answer == null || answer.isEmpty()) {
            return answer;
        }
        try {
            ScanResult result = scan(answer);
            if (result.hits().isEmpty()) {
                return answer;
            }
            logHits(result.hits(), properties.getMode());
            if ("mask".equalsIgnoreCase(properties.getMode())) {
                return applyMask(answer, result.hits());
            }
            return answer;
        } catch (Exception e) {
            LOGGER.warn("【输出脱敏】扫描异常，降级放行原文 | err={}", e.getMessage());
            return answer;
        }
    }

    /** 记录命中摘要，严禁写入原文。 */
    private void logHits(List<Hit> hits, String mode) {
        LOGGER.info("【输出脱敏】命中 | mode={} | count={} | types={}",
            mode, hits.size(), summary(hits));
    }

    /**
     * 创建流式脱敏器。SSE 增量推送时用尾缓冲保证跨 chunk 的 PII 不被拆断后漏脱：
     * 只输出距尾部超过 {@link #STREAM_TAIL} 的稳定前缀，其余留到后续 chunk 合并处理。
     *
     * @return 新的流式脱敏器实例（非线程安全，每条流一个）
     */
    public StreamMasker newStreamMasker() {
        return new StreamMasker(this, properties);
    }

    /** SSE 流式答案脱敏器，逐 chunk 喂入，输出可安全推送的增量文本。 */
    public static final class StreamMasker {

        private final OutputDesensitizer desensitizer;
        private final OutputDesensitizationProperties properties;
        private final StringBuilder pending = new StringBuilder();

        private StreamMasker(OutputDesensitizer desensitizer, OutputDesensitizationProperties properties) {
            this.desensitizer = desensitizer;
            this.properties = properties;
        }

        /**
         * 喂入一个增量片段，返回当前可安全推送的文本。
         *
         * @param delta LLM 增量，可为 null
         * @return 可推送的增量（可能为空串）
         */
        public String push(String delta) {
            if (!properties.isEnabled()) {
                return delta == null ? "" : delta;
            }
            if (delta != null && !delta.isEmpty()) {
                pending.append(delta);
            }
            try {
                int safeEnd = pending.length() - STREAM_TAIL;
                if (safeEnd <= 0) {
                    return "";
                }
                ScanResult scan = desensitizer.scan(pending.toString());
                for (Hit hit : scan.hits()) {
                    // 命中跨越安全边界时整体延后，避免只脱到一半
                    if (hit.start() < safeEnd && hit.end() > safeEnd) {
                        safeEnd = hit.start();
                    }
                }
                if (safeEnd <= 0) {
                    return "";
                }
                String stable = pending.substring(0, safeEnd);
                pending.delete(0, safeEnd);
                return "mask".equalsIgnoreCase(properties.getMode())
                    ? desensitizer.apply(stable)
                    : stable;
            } catch (Exception e) {
                LOGGER.warn("【输出脱敏】流式处理异常，降级放行缓冲 | err={}", e.getMessage());
                String all = pending.toString();
                pending.setLength(0);
                return all;
            }
        }

        /**
         * 流结束时冲刷剩余缓冲。
         *
         * @return 剩余文本（mask 模式下已打码）
         */
        public String finish() {
            if (pending.length() == 0) {
                return "";
            }
            String rest = pending.toString();
            pending.setLength(0);
            return "mask".equalsIgnoreCase(properties.getMode())
                ? desensitizer.apply(rest)
                : rest;
        }
    }
}
