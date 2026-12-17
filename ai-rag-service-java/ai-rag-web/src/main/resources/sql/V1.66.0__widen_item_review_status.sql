-- ============================================================
-- V1.66.0 审批状态列扩容：approved_pending_index 长度 21 > varchar(20)
--
-- 背景：V2 引入 approved_pending_index（已批准待入库），但 V1.44.0 将
--   kb_item.review_status 建为 varchar(20)。MySQL 严格模式下写入该状态会报错，
--   导致审批通过、管理员确认继续都停在 in_review，无法推进到待入库态。
-- 处理：扩到 varchar(32)，同步 COMMENT；存量值不变。
-- 幂等：按 information_schema 判定，重复执行安全。
-- 写法说明：不用 BEGIN...END 过程体（initdb 按分号切分会截断），用 SET @ddl + PREPARE。
-- ============================================================

SET @col_len = (
    SELECT CHARACTER_MAXIMUM_LENGTH FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item'
      AND COLUMN_NAME = 'review_status'
);
SET @ddl = IF(@col_len IS NULL OR @col_len < 32,
    "ALTER TABLE kb_item MODIFY COLUMN review_status varchar(32) NOT NULL DEFAULT 'published' COMMENT '审批发布态：draft|in_review|approved_pending_index|published|pending_delete|deprecated|archived'",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
