-- 文档身份与内容指纹拆分：
--   source_ref  = docKey（稳定身份，业务自带或服务端生成）
--   content_hash = 内容指纹（变化只代表新内容，不代表新文档）
-- 页面上传不再拿"文件名 + 内容 MD5"当身份：同名不同内容视为新文档，
-- 同一 KB 内字节完全相同的重复上传才走幂等。

ALTER TABLE `kb_item`
  ADD COLUMN `content_hash` varchar(64) DEFAULT NULL COMMENT '内容指纹（MD5/SHA256），与文档身份解耦' AFTER `source_ref`;

ALTER TABLE `kb_item`
  ADD KEY `idx_kb_item_kb_content_hash` (`kb_id`, `content_hash`, `is_deleted`);

-- 身份唯一性以知识库为边界：同一外部 ID 允许存在于不同 KB，
-- 同一 KB 内仍禁止重复的 (source_type, docKey, is_deleted)。
ALTER TABLE `kb_item`
  DROP INDEX `uk_kb_item_source_type_source_ref_del`,
  ADD UNIQUE KEY `uk_kb_item_kb_source_ref_del` (`kb_id`, `source_type`, `source_ref`, `is_deleted`);

-- 存量 upload 行的 source_ref 就是文件 MD5，回填到 content_hash；
-- 保留原 source_ref 不动，老数据继续按原身份访问。
UPDATE `kb_item`
SET `content_hash` = `source_ref`
WHERE `source_type` = 'upload'
  AND `source_ref` REGEXP '^[0-9a-fA-F]{32}$';

-- 文本/推送类条目此前把 hash 放在 ext_attrs.contentHash，同步回填。
UPDATE `kb_item`
SET `content_hash` = JSON_UNQUOTE(JSON_EXTRACT(`ext_attrs`, '$.contentHash'))
WHERE `content_hash` IS NULL
  AND `ext_attrs` IS NOT NULL
  AND JSON_VALID(`ext_attrs`)
  AND JSON_EXTRACT(`ext_attrs`, '$.contentHash') IS NOT NULL;
