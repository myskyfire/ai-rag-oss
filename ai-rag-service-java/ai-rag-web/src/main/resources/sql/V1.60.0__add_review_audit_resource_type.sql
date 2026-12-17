-- ============================================================
-- V1.60.0：审批留痕支持 FAQ 实体
--
-- 背景：审批闭环已从文档扩展到 FAQ。kb_review_audit 原 item_id
-- 语义为"知识条目 ID"，FAQ 复用同一张表需区分实体类型，避免
-- 审批历史查询时把文档与 FAQ 的留痕混在一起。
--
-- 兼容：存量记录一律回填 'item'；新列带默认值，旧代码无需改动。
-- ============================================================

ALTER TABLE `kb_review_audit`
  ADD COLUMN `resource_type` varchar(16) NOT NULL DEFAULT 'item'
    COMMENT '审批实体类型：item=知识条目，faq=FAQ' AFTER `item_id`,
  ADD KEY `idx_review_audit_resource` (`resource_type`, `item_id`);
