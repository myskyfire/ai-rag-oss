-- ============================================================
-- V1.55.0: 审计日志补跨系统代人身份字段（N6）
-- 设计依据：WeKnora企业级缺口对标与待补清单.md §4 P0-N6
-- 说明：复用 kb_audit_log，不新增审计表。三列均可空，
--       仅跨系统代人调用时填充；内部用户操作保持 null。
--       不落 Authorization 头/凭据/正文，仅应用标识与 ID。
--
-- 幂等：按 information_schema 判定，用 SET @ddl + PREPARE 条件执行，重复执行安全。
-- ============================================================

SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_audit_log'
      AND COLUMN_NAME = 'system_id'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE `kb_audit_log` ADD COLUMN `system_id` varchar(64) DEFAULT NULL COMMENT '调用方应用标识 systemId（跨系统代人调用时填）' AFTER `team_id`, ADD COLUMN `external_user_id` varchar(128) DEFAULT NULL COMMENT '应用侧用户标识 externalUserId（跨系统代人调用时填）' AFTER `system_id`, ADD COLUMN `on_behalf_of` bigint DEFAULT NULL COMMENT '被代的内部用户ID（跨系统代人调用时填）' AFTER `external_user_id`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
