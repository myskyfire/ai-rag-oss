package com.airag.common.trace;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * G8：解析 {@code X-Langfuse-Metadata} 请求头为业务 KV。
 *
 * <p>支持两种格式：</p>
 * <ol>
 *   <li>JSON 对象：{@code {"team":"rag-core","env":"prod"}}（值必须是标量）</li>
 *   <li>逗号分隔的 key=value：{@code team=rag-core,env=prod}</li>
 * </ol>
 *
 * <p>安全约束：最多 32 key、key 长度 ≤64 且仅允许字母数字/点/下划线/连字符、
 * value 长度 ≤256 且过滤换行（防 header 注入）；内置前缀 {@code gen_ai./rag./trace_id}
 * 直接丢弃，保证与 span 内置字段不冲突。解析异常一律降级为空 Map，不影响主链路。</p>
 */
public final class TraceMetadataParser {

    public static final int MAX_KEYS = 32;
    public static final int MAX_KEY_LEN = 64;
    public static final int MAX_VALUE_LEN = 256;

    private TraceMetadataParser() {
    }

    public static Map<String, String> parse(String header) {
        Map<String, String> result = new LinkedHashMap<>();
        if (header == null || header.isBlank()) {
            return result;
        }
        String trimmed = header.trim();
        if (trimmed.startsWith("{")) {
            parseJsonLike(trimmed, result);
        } else {
            parseKeyValues(trimmed, result);
        }
        return result;
    }

    /** 轻量 JSON 对象解析：只取顶层标量，避免引入 JSON 依赖到 common 模块。 */
    private static void parseJsonLike(String json, Map<String, String> out) {
        int i = 0;
        int n = json.length();
        while (i < n && out.size() < MAX_KEYS) {
            int keyStart = json.indexOf('"', i);
            if (keyStart < 0 || keyStart + 1 >= n) {
                break;
            }
            int keyEnd = json.indexOf('"', keyStart + 1);
            if (keyEnd < 0) {
                break;
            }
            int colon = json.indexOf(':', keyEnd + 1);
            if (colon < 0) {
                break;
            }
            int valStart = colon + 1;
            while (valStart < n && Character.isWhitespace(json.charAt(valStart))) {
                valStart++;
            }
            String value;
            if (valStart < n && json.charAt(valStart) == '"') {
                int valEnd = json.indexOf('"', valStart + 1);
                if (valEnd < 0) {
                    break;
                }
                value = json.substring(valStart + 1, valEnd);
                i = valEnd + 1;
            } else {
                int valEnd = valStart;
                while (valEnd < n && json.charAt(valEnd) != ',' && json.charAt(valEnd) != '}') {
                    valEnd++;
                }
                value = json.substring(valStart, valEnd).trim();
                i = valEnd;
            }
            putIfAllowed(json.substring(keyStart + 1, keyEnd), value, out);
        }
    }

    private static void parseKeyValues(String header, Map<String, String> out) {
        for (String pair : header.split(",")) {
            if (out.size() >= MAX_KEYS) {
                break;
            }
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            putIfAllowed(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim(), out);
        }
    }

    private static void putIfAllowed(String key, String value, Map<String, String> out) {
        if (key == null || value == null) {
            return;
        }
        if (key.isEmpty() || key.length() > MAX_KEY_LEN) {
            return;
        }
        // key 仅允许字母数字、点、下划线、连字符，防注入
        for (int c = 0; c < key.length(); c++) {
            char ch = key.charAt(c);
            boolean ok = Character.isLetterOrDigit(ch) || ch == '.' || ch == '_' || ch == '-';
            if (!ok) {
                return;
            }
        }
        String lower = key.toLowerCase();
        if (lower.startsWith("gen_ai.") || lower.startsWith("rag.")
                || "trace_id".equals(lower) || "traceparent".equals(lower)) {
            return; // 内置前缀保留给 span 原生字段
        }
        String clean = value.replace('\n', ' ').replace('\r', ' ');
        if (clean.length() > MAX_VALUE_LEN) {
            clean = clean.substring(0, MAX_VALUE_LEN);
        }
        out.put(key, clean);
    }
}
