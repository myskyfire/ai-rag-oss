package com.airag.infrastructure.gateway;

import java.util.UUID;

/**
 * 声明式关系同步的一次同步调用关联信息。
 *
 * <p>该对象仅用于同步调用、审计历史和日志关联；不表示 {@code kb_task}、队列消息或回调任务。</p>
 */
public final class RelationshipSyncRunContext {

    private final String runId;
    private final String traceId;

    public RelationshipSyncRunContext(String runId, String traceId) {
        this.runId = runId;
        this.traceId = traceId;
    }

    public static RelationshipSyncRunContext create(String traceId) {
        return new RelationshipSyncRunContext(UUID.randomUUID().toString(), traceId);
    }

    public String getRunId() {
        return runId;
    }

    public String getTraceId() {
        return traceId;
    }
}
