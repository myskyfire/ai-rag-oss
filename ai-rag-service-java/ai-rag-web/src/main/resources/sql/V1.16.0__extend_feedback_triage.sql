-- ============================================================
-- V1.16.0: log_feedback 表补充反馈分类与 triage 字段
-- 设计依据：RAG反馈闭环与知识运营设计文档
--
-- 幂等说明：基线脚本 V1.0.0__init_core_schema.sql 已包含这些列
--       （作为「从零建库」的当前态）。本迁移面向「历史库升级」，
--       因此先做存在性判断，避免按最新基线建库后重复执行
--       报 Duplicate column。可安全重复执行。
--
-- 写法说明：不用 CREATE PROCEDURE / BEGIN...END。本目录脚本由 docker-compose
--       挂载到 /docker-entrypoint-initdb.d，以 `mysql < file.sql` 执行，客户端
--       按分号切分语句会截断过程体。改用 SET @ddl = IF(...) + PREPARE。
--       12 个列原本就在同一条 ALTER 里，整条作为动态 SQL 抛出即可，
--       因此只需判断第一列 category 是否存在。
-- ============================================================

-- 12 列一次性补齐（以 category 作为存在性哨兵，与原脚本判断口径一致）
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'log_feedback'
      AND COLUMN_NAME = 'category'
);
SET @ddl = IF(@col_exists = 0,
    CONCAT(
        'ALTER TABLE log_feedback ',
        "ADD COLUMN category VARCHAR(32) NULL COMMENT '标准化分类：helpful/incorrect/irrelevant/missing/unsafe/stale/source_issue', ",
        "ADD COLUMN triage_status VARCHAR(32) NOT NULL DEFAULT 'new' COMMENT 'triage 状态：new/triaged/converted/resolved/dismissed', ",
        "ADD COLUMN reviewer_id BIGINT NULL COMMENT '审核人内部用户 ID', ",
        "ADD COLUMN triage_reason VARCHAR(512) NULL COMMENT '处置原因', ",
        "ADD COLUMN resolution VARCHAR(512) NULL COMMENT '处置结果', ",
        "ADD COLUMN related_item_id BIGINT NULL COMMENT '关联知识对象 ID', ",
        "ADD COLUMN related_item_version VARCHAR(32) NULL COMMENT '关联知识对象版本', ",
        "ADD COLUMN eval_dataset_id BIGINT NULL COMMENT '转评测后数据集 ID', ",
        "ADD COLUMN eval_case_id BIGINT NULL COMMENT '转评测后用例 ID', ",
        "ADD COLUMN dedupe_key VARCHAR(128) NULL COMMENT '幂等/去重键', ",
        "ADD COLUMN reviewed_at DATETIME NULL COMMENT '审核时间', ",
        'ADD COLUMN updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP'
    ),
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 索引幂等：已存在时跳过
SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'log_feedback'
      AND INDEX_NAME = 'idx_feedback_triage_status'
);
SET @ddl = IF(@idx_exists = 0,
    'CREATE INDEX idx_feedback_triage_status ON log_feedback (triage_status, created_at)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'log_feedback'
      AND INDEX_NAME = 'idx_feedback_category'
);
SET @ddl = IF(@idx_exists = 0,
    'CREATE INDEX idx_feedback_category ON log_feedback (category)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'log_feedback'
      AND INDEX_NAME = 'uk_feedback_dedupe'
);
SET @ddl = IF(@idx_exists = 0,
    'CREATE UNIQUE INDEX uk_feedback_dedupe ON log_feedback (dedupe_key)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
