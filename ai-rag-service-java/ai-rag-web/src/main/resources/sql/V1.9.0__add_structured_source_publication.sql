-- V1.9.0__add_structured_source_publication.sql
-- 结构化来源发布的跨实例幂等记录、正文任务关联和图谱补锚恢复状态。
CREATE TABLE IF NOT EXISTS kb_structured_source_publication (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    caller_sys_id VARCHAR(128) NOT NULL COMMENT '经认证的上游系统标识',
    kb_id BIGINT NOT NULL COMMENT '知识库ID',
    source_namespace VARCHAR(64) NOT NULL COMMENT '服务端派生的声明图命名空间',
    source_ref VARCHAR(500) NOT NULL COMMENT '上游来源范围',
    idempotency_key VARCHAR(128) NOT NULL COMMENT 'HTTP Idempotency-Key',
    request_digest CHAR(64) NOT NULL COMMENT '规范化有效请求SHA-256摘要',
    source_type VARCHAR(64) NOT NULL COMMENT '正文来源类型',
    template_id VARCHAR(128) NOT NULL COMMENT '模板标识',
    template_version VARCHAR(64) NOT NULL COMMENT '模板版本',
    input_format VARCHAR(128) NOT NULL COMMENT '输入格式',
    manifest_json JSON NULL COMMENT '服务端派生、受控字段的声明图快照',
    publication_status VARCHAR(16) NOT NULL COMMENT 'processing|accepted|partial|failed',
    body_status VARCHAR(16) NOT NULL COMMENT 'pending|accepted|completed|partial|failed',
    relationship_status VARCHAR(16) NOT NULL COMMENT 'pending|synced|failed',
    anchor_status VARCHAR(16) NOT NULL COMMENT 'pending|partial|synced|failed',
    response_json JSON NULL COMMENT '可重放的受控发布响应快照',
    error_summary VARCHAR(1000) NULL COMMENT '受控错误摘要',
    graph_retry_count INT NOT NULL DEFAULT 0 COMMENT '图谱同步或补锚重试次数',
    graph_next_retry_at DATETIME NULL COMMENT '下次图谱恢复时间',
    graph_lease_until DATETIME NULL COMMENT '调度实例补锚租约截止时间',
    trace_id VARCHAR(128) NULL COMMENT '首次接收追踪标识',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    completed_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_kb_structured_publication_idempotency (caller_sys_id, kb_id, source_ref, idempotency_key),
    KEY idx_kb_structured_publication_graph_recovery (body_status, anchor_status, graph_next_retry_at, graph_lease_until),
    KEY idx_kb_structured_publication_kb_updated (kb_id, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='结构化来源发布幂等和恢复状态';

CREATE TABLE IF NOT EXISTS kb_structured_source_publication_item (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    publication_id BIGINT NOT NULL COMMENT '结构化发布记录ID',
    external_id VARCHAR(128) NOT NULL COMMENT '声明实体外部ID',
    external_type VARCHAR(64) NOT NULL COMMENT '声明实体类型',
    entity_source_ref VARCHAR(512) NOT NULL COMMENT '正文和图锚定使用的稳定来源引用',
    item_id BIGINT NULL COMMENT '知识条目ID',
    task_code VARCHAR(128) NULL COMMENT '正文索引任务编码',
    task_status VARCHAR(32) NULL COMMENT '最近任务状态',
    body_status VARCHAR(16) NOT NULL COMMENT 'pending|completed|failed',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_kb_structured_publication_item (publication_id, external_id),
    KEY idx_kb_structured_publication_item_task (task_code),
    CONSTRAINT fk_kb_structured_publication_item_publication
        FOREIGN KEY (publication_id) REFERENCES kb_structured_source_publication (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='结构化发布实体与正文任务关联';
