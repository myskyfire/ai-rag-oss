package com.airag.common.trace;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * G8 业务 trace 元数据承载（与 {@link TraceIdHolder} 同生命周期）。
 *
 * <p>请求级 ThreadLocal，存从 {@code X-Langfuse-Metadata} 头解析出的业务 KV，
 * 由 {@code AgentObservability} 在 span 创建时合并进 attrs。约束：</p>
 * <ul>
 *   <li>只接受标量字符串（value 长度 ≤256、无换行），不落 JSON 对象/数组；</li>
 *   <li>最多 32 个 key，防过量上报；</li>
 *   <li>{@code gen_ai.*} / {@code rag.*} / {@code trace_id} 等内置前缀由解析器过滤，
 *       且 span 原生 attr 在业务 KV 之后写入，天然实现"内置优先"。</li>
 * </ul>
 */
public final class TraceMetadataHolder {

    private static final ThreadLocal<Map<String, String>> METADATA =
            ThreadLocal.withInitial(LinkedHashMap::new);

    private TraceMetadataHolder() {
    }

    public static void set(Map<String, String> metadata) {
        METADATA.set(metadata == null ? new LinkedHashMap<>() : new LinkedHashMap<>(metadata));
    }

    /** 返回只读快照，避免调用方修改影响后续 span。 */
    public static Map<String, String> snapshot() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(METADATA.get()));
    }

    public static boolean isEmpty() {
        return METADATA.get().isEmpty();
    }

    public static void clear() {
        METADATA.remove();
    }
}
