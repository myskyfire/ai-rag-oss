-- ============================================================
-- V1.6.0: kb_replica_compensation 表增加重试字段
-- 设计依据：RAG索引双写一致性与可靠性设计文档、RAG知识库表结构详细设计.md §8.20
-- 说明：Neo4j 图清理失败写入补偿记录后，由 TaskCompensationScheduler 定时重放；
--       重放失败未达上限时重置为 pending 并安排下次重试，达到上限后才最终 failed。
--
-- 幂等说明：基线脚本 V1.0.0__init_core_schema.sql 已包含这三列（作为「从零建库」的当前态）。
--       本迁移面向「历史库升级」，为避免在按最新基线建库后重复执行报 Duplicate column，
--       所有列与索引均先做存在性判断，可安全重复执行。
--
-- 写法说明：不用 CREATE PROCEDURE / BEGIN...END。本目录脚本由 docker-compose
--       挂载到 /docker-entrypoint-initdb.d，以 `mysql < file.sql` 执行，客户端
--       按分号切分语句会截断过程体。改用 SET @ddl = IF(...) + PREPARE。
-- ============================================================

-- 列：retry_count
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_replica_compensation'
      AND COLUMN_NAME = 'retry_count'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE kb_replica_compensation ADD COLUMN retry_count INT NOT NULL DEFAULT 0 COMMENT '当前重试次数'",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 列：max_retry_count
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_replica_compensation'
      AND COLUMN_NAME = 'max_retry_count'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE kb_replica_compensation ADD COLUMN max_retry_count INT NOT NULL DEFAULT 3 COMMENT '最大重试次数'",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 列：next_retry_time
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_replica_compensation'
      AND COLUMN_NAME = 'next_retry_time'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE kb_replica_compensation ADD COLUMN next_retry_time DATETIME DEFAULT NULL COMMENT '下次重试时间'",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 索引：idx_kb_replica_compensation_next_retry
SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_replica_compensation'
      AND INDEX_NAME = 'idx_kb_replica_compensation_next_retry'
);
SET @ddl = IF(@idx_exists = 0,
    'CREATE INDEX idx_kb_replica_compensation_next_retry ON kb_replica_compensation (next_retry_time)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
