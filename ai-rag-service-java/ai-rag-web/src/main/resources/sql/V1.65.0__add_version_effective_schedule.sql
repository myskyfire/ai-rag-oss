-- ============================================================
-- V1.65.0 版本定时生效（排期发布）
--
-- 背景：
--   需要对「已有文档的下一个版本」排期生效：例如当前生效版本 V19，
--   V20 提前上传、解析、建向量，但到 2027-01-01 00:00 才切换生效。
--   这与「新文档定时可见」不同——这里文档一直可见，变的是哪个版本的 chunk 生效。
--
-- 机制（复用现有多版本 is_effective 翻转）：
--   1. 提前上传的新版本写入 kb_item_version，effective_state='scheduled'、
--      effective_at=计划生效时刻；对应 chunk 写 is_effective=0（不参与检索）。
--   2. 定时扫描器到点后创建 ROLLBACK 任务（payload 带 contentVersion=目标 version_seq），
--      复用 Python 现有 set_effective_version 三处标记翻转，瞬时切换。
--   3. 翻转成功后 Java 回调把 kb_item.effective_version 同步到目标版本并 bumpContent 失效缓存。
--
-- 存量兼容：effective_at 为 NULL、effective_state 缺省 'active' 表示立即生效，
--   行为与本迁移前完全一致；唯一索引不受影响。
--
-- 幂等说明：全部 DDL 先做存在性判断，可安全重复执行。
-- 写法说明：不用 BEGIN...END 过程体（initdb 按分号切分会截断），用 SET @ddl + PREPARE。
-- ============================================================

-- 列：kb_item_version.effective_at（计划生效时间）
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item_version'
      AND COLUMN_NAME = 'effective_at'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE kb_item_version ADD COLUMN effective_at datetime DEFAULT NULL COMMENT '计划生效时间；NULL或已到点=立即生效，未来时刻=排期待生效' AFTER published_at",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 列：kb_item_version.effective_state（生效排期状态）
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item_version'
      AND COLUMN_NAME = 'effective_state'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE kb_item_version ADD COLUMN effective_state varchar(16) NOT NULL DEFAULT 'active' COMMENT '生效排期状态：active=立即生效/已生效，scheduled=待到点生效，fired=已触发翻转' AFTER effective_at",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 索引：定时扫描待生效版本（effective_state + effective_at 范围查询）
SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item_version'
      AND INDEX_NAME = 'idx_kb_item_version_due'
);
SET @ddl = IF(@idx_exists = 0,
    "CREATE INDEX idx_kb_item_version_due ON kb_item_version (effective_state, effective_at)",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
