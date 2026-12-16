-- V1.0.0.2__init_log_query.sql
-- 查询日志表，记录检索与问答日志，用于评估、审计和调优。

CREATE TABLE IF NOT EXISTS log_query (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    trace_id VARCHAR(64) DEFAULT NULL COMMENT '链路追踪ID',
    user_id BIGINT DEFAULT NULL COMMENT '查询用户',
    kb_id BIGINT DEFAULT NULL COMMENT '查询知识库',
    query_text TEXT NOT NULL COMMENT '查询文本',
    query_type VARCHAR(32) NOT NULL DEFAULT 'search' COMMENT 'search|ask',
    result_count INT NOT NULL DEFAULT 0 COMMENT '返回结果数',
    top_result_ids JSON DEFAULT NULL COMMENT '命中对象ID列表',
    top_chunk_ids JSON DEFAULT NULL COMMENT '命中分片ID列表',
    answer_text TEXT DEFAULT NULL COMMENT '生成答案（ask类型时填充）',
    latency_ms INT DEFAULT NULL COMMENT '总耗时(毫秒)',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '查询时间',
    PRIMARY KEY (id),
    KEY idx_log_query_trace_id (trace_id),
    KEY idx_log_query_user_id (user_id),
    KEY idx_log_query_kb_id (kb_id),
    KEY idx_log_query_query_type (query_type),
    KEY idx_log_query_latency_ms (latency_ms),
    KEY idx_log_query_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='查询日志表';
