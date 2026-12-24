-- 知识生命周期审批流（P1-7）：草稿→评审→发布→弃用→归档 单级审批
-- 设计依据：RAG行级ABAC与知识生命周期审批流实施方案.md §6（仅实施生命周期部分，ABAC 不做）
-- 注意：与 V1.29.0 的 lifecycle_state（归档/保留期治理）是两个正交维度：
--   review_status 管"内容是否经过评审发布"，lifecycle_state 管"治理策略做了什么"。
-- 存量数据默认 published，向前兼容（不影响既有检索行为）。
--
-- 幂等：按 information_schema 判定，用 SET @ddl + PREPARE 条件执行，重复执行安全。

-- 1) 审批字段（按 review_status 判定是否已存在；已存在则连同列宽（V1.66 已扩容）一并跳过）
SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item'
      AND COLUMN_NAME = 'review_status'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE `kb_item` ADD COLUMN `review_status` varchar(20) NOT NULL DEFAULT 'published' COMMENT '审批发布态：draft|in_review|published|deprecated|archived' AFTER `lifecycle_state`, ADD COLUMN `steward` varchar(64) DEFAULT NULL COMMENT '内容责任人（steward）' AFTER `review_status`, ADD COLUMN `reviewer` varchar(64) DEFAULT NULL COMMENT '审批人' AFTER `steward`, ADD COLUMN `submitted_at` datetime DEFAULT NULL COMMENT '提交评审时间' AFTER `reviewer`, ADD COLUMN `review_comment` varchar(512) DEFAULT NULL COMMENT '审批意见（驳回原因等）' AFTER `submitted_at`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2) 审批态索引（已存在则跳过）
SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item'
      AND INDEX_NAME = 'idx_kb_item_review_status'
);
SET @ddl = IF(@has_idx = 0,
    "ALTER TABLE `kb_item` ADD KEY `idx_kb_item_review_status` (`review_status`)",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3) 审批留痕：记录每次状态跃迁，可审计
CREATE TABLE IF NOT EXISTS `kb_review_audit` (
  `id`           BIGINT NOT NULL AUTO_INCREMENT,
  `item_id`      BIGINT NOT NULL COMMENT '知识条目 ID',
  `from_status`  varchar(20) NOT NULL,
  `to_status`    varchar(20) NOT NULL,
  `actor`        varchar(64) NOT NULL COMMENT '操作人 userId',
  `action`       varchar(20) NOT NULL COMMENT 'submit|approve|reject|deprecate|archive|restore',
  `comment`      varchar(512) DEFAULT NULL,
  `created_at`   datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_review_audit_item` (`item_id`),
  KEY `idx_review_audit_created` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识生命周期审批留痕';
