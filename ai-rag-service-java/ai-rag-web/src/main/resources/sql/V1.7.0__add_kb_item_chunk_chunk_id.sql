-- ============================================================
-- V1.7.0: kb_item_chunk 表增加 chunk_id 列
-- 设计依据：RAG内部接口协议（Java↔Python）、RAG索引双写一致性与可靠性设计文档
-- 说明：明确跨系统的唯一分块标识。Neo4j Chunk.chunk_id 使用分块逻辑标识
--       （{task_code}-{idx+1}），与 kb_item_chunk.vector_id 语义分离。
--       单分块删除时 Java 透传真实 chunk_id，避免历史/重建/外部导入数据
--       因 vector_id 与 Neo4j chunk_id 不一致导致图数据删除失败。
--
-- 幂等说明：基线脚本 V1.0.0__init_core_schema.sql 已包含该列（作为「从零建库」的当前态）。
--       本迁移面向「历史库升级」，列与索引均先做存在性判断，可安全重复执行。
--
-- 写法说明：不用 CREATE PROCEDURE / BEGIN...END。本目录脚本由 docker-compose
--       挂载到 /docker-entrypoint-initdb.d，以 `mysql < file.sql` 执行，客户端
--       按分号切分语句会截断过程体。改用 SET @ddl = IF(...) + PREPARE。
-- ============================================================

-- 列：chunk_id
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item_chunk'
      AND COLUMN_NAME = 'chunk_id'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE kb_item_chunk ADD COLUMN chunk_id varchar(128) DEFAULT NULL COMMENT '分片逻辑标识（与 Neo4j Chunk.chunk_id 一致）' AFTER chunk_summary",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 历史数据回填：旧版本 vector_id 与 Neo4j Chunk.chunk_id 同源，缺失时回填以保证单分块图删除可精确定位
UPDATE kb_item_chunk SET chunk_id = vector_id WHERE chunk_id IS NULL AND vector_id IS NOT NULL;

-- 索引：idx_kb_item_chunk_chunk_id
SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item_chunk'
      AND INDEX_NAME = 'idx_kb_item_chunk_chunk_id'
);
SET @ddl = IF(@idx_exists = 0,
    'CREATE INDEX idx_kb_item_chunk_chunk_id ON kb_item_chunk (chunk_id)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
