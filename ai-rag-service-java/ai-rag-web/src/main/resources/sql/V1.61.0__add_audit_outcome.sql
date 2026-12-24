-- ============================================================
-- V1.61.0: 审计日志补 outcome 六态 + 拒绝记录（G1，对标 WeKnora audit_logs.outcome）
-- 设计依据：可观测与审计增强方案（对标WeKnora差距补齐）.md §5 E1
-- 说明：
--   1) 新增 outcome 列（success/accepted/denied/failed/partial/canceled），
--      旧的 success 布尔列保留兼容（由 outcome 派生，仅 success/accepted 为真）；
--   2) 鉴权拒绝（401/403）落 denied 记录，path 只写归一化路由模板，
--      不落原始 URL，防探测灌水；
--   3) 版本必须 > baseline 1.60.0，否则老库 baseline 会跳过本脚本。
-- 幂等：按 information_schema 判定，用 SET @ddl + PREPARE 条件执行，重复执行安全。
-- ============================================================

-- 1) 补 outcome 与 route_template 列（按 outcome 判定是否已存在）
SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_audit_log'
      AND COLUMN_NAME = 'outcome'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE `kb_audit_log` ADD COLUMN `outcome` varchar(16) DEFAULT NULL COMMENT '审计结果六态：success/accepted/denied/failed/partial/canceled（旧 success 列保留兼容）' AFTER `success`, ADD COLUMN `route_template` varchar(256) DEFAULT NULL COMMENT '归一化路由模板（如 /rag/kbs/{kbId}）；仅 denied 记录填写，只落模板不落原始 URL' AFTER `path`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2) outcome + 时间索引（已存在则跳过）
SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_audit_log'
      AND INDEX_NAME = 'idx_audit_log_outcome'
);
SET @ddl = IF(@has_idx = 0,
    "ALTER TABLE `kb_audit_log` ADD KEY `idx_audit_log_outcome` (`outcome`, `created_at`)",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
