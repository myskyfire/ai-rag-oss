-- FAQ 结构增强：反例问 / 审核态 / 生效范围 / 来源回链
-- 设计依据：四问题诊断与规划.md 问题3（业界 FAQ 四段式：标准问+相似问+反例问+答案）
-- 已有字段：question(标准问) / question_alias(相似问JSON) / answer / owner_id / version_no / source_url
--
-- 幂等：按 information_schema 判定，用 SET @ddl + PREPARE 条件执行，重复执行安全。

-- 1) 补字段（五列同批添加，按第一列判定是否已存在）
SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_faq'
      AND COLUMN_NAME = 'negative_questions'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE `kb_faq` ADD COLUMN `negative_questions` json DEFAULT NULL COMMENT '反例问数组(JSON)，命中则剔除该条目，不写入正文索引' AFTER `question_alias`, ADD COLUMN `review_status` varchar(32) NOT NULL DEFAULT 'approved' COMMENT '审核态：pending=待审，approved=已通过，rejected=已驳回' AFTER `status`, ADD COLUMN `effective_from` datetime DEFAULT NULL COMMENT '生效起始时间（NULL=无限制）' AFTER `review_status`, ADD COLUMN `effective_to` datetime DEFAULT NULL COMMENT '生效结束时间（NULL=无限制，到期自动失效）' AFTER `effective_from`, ADD COLUMN `source_doc_key` varchar(128) DEFAULT NULL COMMENT '来源文档稳定键，回链文件/版本/条款' AFTER `source_url`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2) 审核态与生效范围索引，便于检索时快速过滤 approved+active（已存在则跳过）
SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_faq'
      AND INDEX_NAME = 'idx_kb_faq_review_status'
);
SET @ddl = IF(@has_idx = 0,
    "ALTER TABLE `kb_faq` ADD KEY `idx_kb_faq_review_status` (`review_status`)",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_faq'
      AND INDEX_NAME = 'idx_kb_faq_effective'
);
SET @ddl = IF(@has_idx = 0,
    "ALTER TABLE `kb_faq` ADD KEY `idx_kb_faq_effective` (`effective_from`, `effective_to`)",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
