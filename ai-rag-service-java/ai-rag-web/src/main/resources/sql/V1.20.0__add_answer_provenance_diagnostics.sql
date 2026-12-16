-- ============================================================
-- V1.20.0: 问答证据溯源与诊断快照（旁路能力）
-- 不写入密钥、Authorization、连接串、完整 prompt 或异常栈。
--
-- 幂等说明：ALTER 的列先做存在性判断；建表已带 IF NOT EXISTS。可安全重复执行。
--       写法说明：不用 CREATE PROCEDURE / BEGIN...END。本目录脚本由 docker-compose
--       挂载到 /docker-entrypoint-initdb.d，以 `mysql < file.sql` 执行，客户端
--       按分号切分语句会截断过程体。改用 SET @ddl = IF(...) + PREPARE。
-- ============================================================

-- log_query：3 列（以 answer_grounding_status 作为存在性哨兵）
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'log_query'
      AND COLUMN_NAME = 'answer_grounding_status'
);
SET @ddl = IF(@col_exists = 0,
    CONCAT(
        'ALTER TABLE log_query ',
        "ADD COLUMN answer_grounding_status varchar(32) DEFAULT NULL COMMENT 'grounded/partially_grounded/ungrounded/disabled', ",
        "ADD COLUMN prompt_version_id bigint DEFAULT NULL COMMENT '实际使用的 Prompt 版本', ",
        "ADD COLUMN answer_provenance_id bigint DEFAULT NULL COMMENT '问答证据溯源记录ID'"
    ),
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS kb_answer_provenance (
    id bigint NOT NULL COMMENT '主键',
    query_log_id bigint NOT NULL COMMENT '关联 log_query',
    trace_id varchar(64) DEFAULT NULL,
    user_id bigint DEFAULT NULL,
    kb_id bigint DEFAULT NULL,
    schema_version varchar(32) NOT NULL DEFAULT 'v1',
    grounding_status varchar(32) DEFAULT NULL,
    citation_coverage decimal(8,4) DEFAULT NULL,
    prompt_version_id bigint DEFAULT NULL,
    model_code varchar(128) DEFAULT NULL,
    context_fingerprint varchar(128) DEFAULT NULL,
    citations_json json DEFAULT NULL COMMENT '仅受控引用描述，不含完整正文',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_answer_provenance_query_log (query_log_id),
    KEY idx_answer_provenance_kb_created (kb_id, created_at),
    KEY idx_answer_provenance_trace (trace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='问答证据溯源';

CREATE TABLE IF NOT EXISTS kb_answer_provenance_source (
    id bigint NOT NULL COMMENT '主键',
    provenance_id bigint NOT NULL COMMENT '关联溯源记录',
    citation_key varchar(32) NOT NULL,
    item_id bigint DEFAULT NULL,
    chunk_id varchar(128) DEFAULT NULL,
    kb_id bigint DEFAULT NULL,
    rank_no int DEFAULT NULL,
    score decimal(12,8) DEFAULT NULL,
    source_descriptor_json json DEFAULT NULL COMMENT '标题/来源/短摘录等受控描述',
    content_fingerprint varchar(128) DEFAULT NULL,
    validity varchar(32) NOT NULL DEFAULT 'valid',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_provenance_source_key (provenance_id, citation_key),
    KEY idx_provenance_source_item (item_id),
    KEY idx_provenance_source_chunk (chunk_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='问答证据来源明细';

CREATE TABLE IF NOT EXISTS kb_answer_diagnostic_snapshot (
    id bigint NOT NULL COMMENT '主键',
    provenance_id bigint NOT NULL COMMENT '关联证据溯源',
    query_log_id bigint NOT NULL COMMENT '关联查询日志',
    schema_version varchar(32) NOT NULL DEFAULT 'v1',
    checksum varchar(128) NOT NULL COMMENT '受控快照内容哈希',
    summary_json json NOT NULL COMMENT '检索/上下文/配置/引用低敏诊断快照',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_diagnostic_query_log (query_log_id),
    KEY idx_diagnostic_provenance (provenance_id),
    KEY idx_diagnostic_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='问答执行诊断快照（非确定性replay）';
