-- ============================================================
-- V1.13.0: kb_source_sync_run 表补充 Worker 上报的执行进度与结果字段
-- 设计依据：结构化数据源同步设计方案
--
-- 幂等说明：所有列先做存在性判断，可安全重复执行。
--       写法说明：不用 CREATE PROCEDURE / BEGIN...END。本目录脚本由 docker-compose
--       挂载到 /docker-entrypoint-initdb.d，以 `mysql < file.sql` 执行，客户端
--       按分号切分语句会截断过程体。改用 SET @ddl = IF(...) + PREPARE。
-- ============================================================

-- 10 列一次性补齐（以 phase 作为存在性哨兵）
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_source_sync_run'
      AND COLUMN_NAME = 'phase'
);
SET @ddl = IF(@col_exists = 0,
    CONCAT(
        'ALTER TABLE kb_source_sync_run ',
        "ADD COLUMN phase VARCHAR(64) NULL COMMENT 'Worker reported sync phase', ",
        "ADD COLUMN progress_percent INT NULL COMMENT 'Worker reported progress percentage (0-100)', ",
        "ADD COLUMN total_items INT NOT NULL DEFAULT 0 COMMENT 'Discovered items count', ",
        "ADD COLUMN created_count INT NOT NULL DEFAULT 0 COMMENT 'Created knowledge objects count', ",
        "ADD COLUMN updated_count INT NOT NULL DEFAULT 0 COMMENT 'Updated knowledge objects count', ",
        "ADD COLUMN unchanged_count INT NOT NULL DEFAULT 0 COMMENT 'Unchanged knowledge objects count', ",
        "ADD COLUMN deleted_count INT NOT NULL DEFAULT 0 COMMENT 'Reconciled deleted knowledge objects count', ",
        "ADD COLUMN failed_count INT NOT NULL DEFAULT 0 COMMENT 'Failed source objects count', ",
        "ADD COLUMN error_code VARCHAR(64) NULL COMMENT 'Controlled worker error code', ",
        "ADD COLUMN result_summary_json JSON NULL COMMENT 'Sanitized versioned operation result summary'"
    ),
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
