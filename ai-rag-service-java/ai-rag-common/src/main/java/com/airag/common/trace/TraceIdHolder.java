package com.airag.common.trace;

import java.util.UUID;

public final class TraceIdHolder {

    private static final ThreadLocal<String> TRACE_ID = new ThreadLocal<String>();

    private TraceIdHolder() {
    }

    public static String getOrCreate() {
        String value = TRACE_ID.get();
        if (value == null || value.trim().isEmpty()) {
            value = UUID.randomUUID().toString();
            TRACE_ID.set(value);
        }
        return value;
    }

    public static void set(String traceId) {
        TRACE_ID.set(traceId);
    }

    public static void clear() {
        TRACE_ID.remove();
    }
}
