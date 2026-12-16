-- ============================================================
-- V1.1.1: kb_knowledge_base 表加 parent_id（知识库间文件夹嵌套）
-- 设计依据：RAG知识库表结构详细设计.md §8.5
--
-- 幂等说明：基线脚本 V1.0.0__init_core_schema.sql 已包含该列与索引
--       （作为「从零建库」的当前态）。本迁移面向「历史库升级」，
--       列与索引均先做存在性判断，可安全重复执行。
--
-- 写法说明：刻意不用 CREATE PROCEDURE / BEGIN...END。
--       本目录的脚本由 docker-compose 挂载到 /docker-entrypoint-initdb.d，
--       由 MySQL 官方镜像以 `mysql < file.sql` 逐文件灌入；该模式下客户端
--       按分号切分语句，过程体内部分号会把 CREATE PROCEDURE 截断。
--       改用 SET @ddl = IF(...) + PREPARE 动态 SQL，单条语句即可完成
--       条件 DDL，无需 DELIMITER，也不依赖客户端指令。
-- ============================================================

-- 列：parent_id
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_knowledge_base'
      AND COLUMN_NAME = 'parent_id'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE kb_knowledge_base ADD COLUMN parent_id BIGINT DEFAULT NULL COMMENT '父级知识库ID，用于知识库文件夹嵌套'",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 索引：idx_kb_knowledge_base_parent_id
SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_knowledge_base'
      AND INDEX_NAME = 'idx_kb_knowledge_base_parent_id'
);
SET @ddl = IF(@idx_exists = 0,
    'CREATE INDEX idx_kb_knowledge_base_parent_id ON kb_knowledge_base (parent_id)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
