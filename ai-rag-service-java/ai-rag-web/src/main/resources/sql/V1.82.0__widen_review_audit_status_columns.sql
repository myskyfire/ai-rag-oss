-- ============================================================
-- V1.82.0 审批留痕状态列扩容：approved_pending_index 长度 21 > varchar(20)
--
-- 背景：V2 引入 approved_pending_index（已批准待入库），V1.66.0 只扩容了
--   kb_item.review_status，遗漏了审批留痕表 kb_review_audit 的 from_status /
--   to_status（V1.44.0 建为 varchar(20)）。MySQL 严格模式下审批通过写留痕
--   报 Data too long，而留痕写入为 best-effort（catch 后仅告警），
--   表现为审批成功但审计记录静默丢失。
-- 处理：两列统一扩到 varchar(32)，与 kb_item.review_status 口径一致；存量值不变。
-- 幂等：按 information_schema 判定，重复执行安全。
-- 写法说明：不用 BEGIN...END 过程体（initdb 按分号切分会截断），用 SET @ddl + PREPARE。
-- ============================================================

SET @from_len = (
    SELECT CHARACTER_MAXIMUM_LENGTH FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_review_audit'
      AND COLUMN_NAME = 'from_status'
);
SET @ddl = IF(@from_len IS NULL OR @from_len < 32,
    "ALTER TABLE kb_review_audit MODIFY COLUMN from_status varchar(32) NOT NULL COMMENT '跃迁前状态'",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @to_len = (
    SELECT CHARACTER_MAXIMUM_LENGTH FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_review_audit'
      AND COLUMN_NAME = 'to_status'
);
SET @ddl = IF(@to_len IS NULL OR @to_len < 32,
    "ALTER TABLE kb_review_audit MODIFY COLUMN to_status varchar(32) NOT NULL COMMENT '跃迁后状态'",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
