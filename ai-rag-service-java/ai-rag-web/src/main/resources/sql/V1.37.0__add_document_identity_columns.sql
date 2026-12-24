-- 文档身份与内容指纹拆分：
--   source_ref  = docKey（稳定身份，业务自带或服务端生成）
--   content_hash = 内容指纹（变化只代表新内容，不代表新文档）
-- 页面上传不再拿"文件名 + 内容 MD5"当身份：同名不同内容视为新文档，
-- 同一 KB 内字节完全相同的重复上传才走幂等。
--
-- 幂等说明：V1.0.0 初始建表脚本已收录 content_hash 列、idx_kb_item_kb_content_hash
-- 与 uk_kb_item_kb_source_ref_del（全新库按序执行时这些对象已存在）。本脚本改为
-- 按 information_schema 判定、用 SET @ddl + PREPARE 条件执行，重复执行安全。
-- 不用 BEGIN...END 过程体（initdb 按分号切分会截断）。

-- 1) 加列 content_hash（全新库已存在则跳过）
SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item'
      AND COLUMN_NAME = 'content_hash'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE `kb_item` ADD COLUMN `content_hash` varchar(64) DEFAULT NULL COMMENT '内容指纹（MD5/SHA256），与文档身份解耦' AFTER `source_ref`",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2) 加索引 idx_kb_item_kb_content_hash（已存在则跳过）
SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item'
      AND INDEX_NAME = 'idx_kb_item_kb_content_hash'
);
SET @ddl = IF(@has_idx = 0,
    "ALTER TABLE `kb_item` ADD KEY `idx_kb_item_kb_content_hash` (`kb_id`, `content_hash`, `is_deleted`)",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3) 身份唯一性以知识库为边界：同一外部 ID 允许存在于不同 KB，
--    同一 KB 内仍禁止重复的 (source_type, docKey, is_deleted)。
--    老唯一键 uk_kb_item_source_type_source_ref_del 存在才删；新键不存在才加。
SET @old_uk = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item'
      AND INDEX_NAME = 'uk_kb_item_source_type_source_ref_del'
);
SET @ddl = IF(@old_uk > 0,
    "ALTER TABLE `kb_item` DROP INDEX `uk_kb_item_source_type_source_ref_del`",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @new_uk = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item'
      AND INDEX_NAME = 'uk_kb_item_kb_source_ref_del'
);
SET @ddl = IF(@new_uk = 0,
    "ALTER TABLE `kb_item` ADD UNIQUE KEY `uk_kb_item_kb_source_ref_del` (`kb_id`, `source_type`, `source_ref`, `is_deleted`)",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 4) 存量回填：upload 行 source_ref 即文件 MD5，回填 content_hash；
--    保留原 source_ref 不动，老数据继续按原身份访问。
UPDATE `kb_item`
SET `content_hash` = `source_ref`
WHERE `source_type` = 'upload'
  AND `source_ref` REGEXP '^[0-9a-fA-F]{32}$'
  AND `content_hash` IS NULL;

-- 5) 文本/推送类条目此前把 hash 放在 ext_attrs.contentHash，同步回填。
UPDATE `kb_item`
SET `content_hash` = JSON_UNQUOTE(JSON_EXTRACT(`ext_attrs`, '$.contentHash'))
WHERE `content_hash` IS NULL
  AND `ext_attrs` IS NOT NULL
  AND JSON_VALID(`ext_attrs`)
  AND JSON_EXTRACT(`ext_attrs`, '$.contentHash') IS NOT NULL;
