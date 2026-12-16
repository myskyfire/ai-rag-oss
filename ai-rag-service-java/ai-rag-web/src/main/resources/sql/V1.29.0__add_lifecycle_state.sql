-- V1.29.0__add_lifecycle_state.sql
-- 保留期与自动归档（能力 3）：给 kb_item 增加独立的生命周期状态列。
--
-- 为什么不复用 status 列：
--   status 已被上传/解析生命周期占用（draft/active/parsing/failed/deleted），
--   再往里塞 archived/pending_purge 会让「解析失败但已归档」这类组合态无法表达，
--   也会让现有的 status='active' 判断（检索过滤、列表查询）产生歧义。
--
-- WHY archived_at 独立一列：
--   判定「保留期到期」和「回收站宽限期」都需要「进入该状态的时间」，
--   用 updated_at 不行——任何一次元数据修改都会刷新 updated_at，导致宽限期被无限延长。
--
-- 幂等说明：基线脚本 V1.0.0__init_core_schema.sql 已包含这两列与索引
--       （作为「从零建库」的当前态）。本迁移面向「历史库升级」，
--       全部先做存在性判断，可安全重复执行。
--
-- 写法说明：不用 CREATE PROCEDURE / BEGIN...END。本目录脚本由 docker-compose
--       挂载到 /docker-entrypoint-initdb.d，以 `mysql < file.sql` 执行，客户端
--       按分号切分语句会截断过程体。改用 SET @ddl = IF(...) + PREPARE。

-- 列：lifecycle_state
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item'
      AND COLUMN_NAME = 'lifecycle_state'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE kb_item ADD COLUMN lifecycle_state VARCHAR(32) NOT NULL DEFAULT 'active' COMMENT '生命周期状态：active=正常 / archived=已归档 / pending_purge=待清理'",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 列：lifecycle_updated_at
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item'
      AND COLUMN_NAME = 'lifecycle_updated_at'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE kb_item ADD COLUMN lifecycle_updated_at DATETIME DEFAULT NULL COMMENT '进入当前生命周期状态的时间，用于保留期与宽限期判定'",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 索引：idx_kb_item_lifecycle
SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item'
      AND INDEX_NAME = 'idx_kb_item_lifecycle'
);
SET @ddl = IF(@idx_exists = 0,
    'CREATE INDEX idx_kb_item_lifecycle ON kb_item (lifecycle_state, lifecycle_updated_at)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 索引：idx_kb_item_kb_lifecycle
SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item'
      AND INDEX_NAME = 'idx_kb_item_kb_lifecycle'
);
SET @ddl = IF(@idx_exists = 0,
    'CREATE INDEX idx_kb_item_kb_lifecycle ON kb_item (kb_id, lifecycle_state)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 存量数据回填：已软删除的条目直接视为待清理，避免被归档策略重复处理。
-- 注意 is_deleted=1 的条目在检索/列表链路已被排除，这里只是让口径一致。
UPDATE kb_item
   SET lifecycle_state = 'pending_purge',
       lifecycle_updated_at = COALESCE(updated_at, created_at, NOW())
 WHERE is_deleted = 1
   AND lifecycle_state = 'active';
