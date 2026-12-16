-- V1.11.0__add_relationship_source_sync_history.sql
-- 声明式关系来源登记与同步完成记录；同步仍在请求内完成，不创建 kb_task、队列或回调。
CREATE TABLE IF NOT EXISTS kb_relationship_source (
    id BIGINT NOT NULL COMMENT '主键（MyBatis-Plus ASSIGN_ID）',
    kb_id BIGINT NOT NULL COMMENT '知识库主键',
    source_namespace VARCHAR(64) NOT NULL COMMENT '受控声明图来源命名空间',
    source_ref VARCHAR(512) NOT NULL COMMENT '来源稳定引用',
    version VARCHAR(128) NOT NULL DEFAULT '' COMMENT '来源版本',
    manifest_json TEXT NOT NULL COMMENT '字段白名单净化后的 manifest 快照，不含正文、令牌、凭据或 Cypher',
    status VARCHAR(32) NOT NULL COMMENT '最近同步结果：success/failed',
    last_synced_at DATETIME NULL COMMENT '最近成功同步时间',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_relationship_source_scope (kb_id, source_namespace, source_ref),
    KEY idx_relationship_source_kb_namespace_updated (kb_id, source_namespace, updated_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='声明式关系来源登记';

CREATE TABLE IF NOT EXISTS kb_relationship_sync_history (
    id BIGINT NOT NULL COMMENT '主键（MyBatis-Plus ASSIGN_ID）',
    source_id BIGINT NOT NULL COMMENT '关系来源主键（逻辑关联，不设外键）',
    kb_id BIGINT NOT NULL COMMENT '知识库主键',
    source_namespace VARCHAR(64) NOT NULL COMMENT '受控声明图来源命名空间',
    source_ref VARCHAR(512) NOT NULL COMMENT '来源稳定引用',
    version VARCHAR(128) NOT NULL DEFAULT '' COMMENT '来源版本',
    run_id VARCHAR(64) NOT NULL COMMENT 'Java 控制面生成的完成同步调用标识，不是任务 ID',
    trace_id VARCHAR(64) NULL COMMENT '跨 Java/Python 的请求追踪标识',
    operation_status VARCHAR(32) NOT NULL COMMENT '同步结果：success/failed',
    entity_count INT NOT NULL DEFAULT 0 COMMENT '来源实体总数',
    relation_count INT NOT NULL DEFAULT 0 COMMENT '来源关系总数',
    anchored_entities INT NOT NULL DEFAULT 0 COMMENT '已锚定实体数',
    unanchored_entities INT NOT NULL DEFAULT 0 COMMENT '未锚定实体数',
    deleted_relations INT NOT NULL DEFAULT 0 COMMENT '删除关系数',
    deleted_entities INT NOT NULL DEFAULT 0 COMMENT '删除实体数',
    error_summary VARCHAR(512) NULL COMMENT '仅受控错误聚合摘要，不保存下游原始异常',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_relationship_sync_history_run_id (run_id),
    KEY idx_relationship_sync_history_kb_created (kb_id, created_at, id),
    KEY idx_relationship_sync_history_kb_namespace_created (kb_id, source_namespace, created_at, id),
    KEY idx_relationship_sync_history_trace_id (trace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='声明式关系同步完成记录（非异步任务）';
