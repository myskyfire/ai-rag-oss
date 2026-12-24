-- =====================================================
-- V1.56.0__add_api_key_expiry_scope.sql
-- N7：API Key 增加过期时间与权限范围（安全加固）
--
-- 背景：原 kb_api_key 无过期、无 scope，长期高权限 key 一旦泄露风险不可控。
-- 约定：
--   * expires_at：过期时间。新建 key 必填（默认 90 天）；NULL 仅表示历史存量 key，
--     兼容放行，但不再新建无过期 key。过期 key 在鉴权时拒收。
--   * scopes：权限范围，逗号分隔（如 api:push）。NULL/空表示历史存量 key，全权限放行；
--     新建 key 默认授予 api:push。
-- 不做：不强制自动轮换（内部系统，按季度人工复核即可）。
--
-- 幂等：按 information_schema 判定，用 SET @ddl + PREPARE 条件执行，重复执行安全。
-- =====================================================

SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_api_key'
      AND COLUMN_NAME = 'expires_at'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE `kb_api_key` ADD COLUMN `expires_at` datetime DEFAULT NULL COMMENT '过期时间；NULL=历史存量key（兼容放行，不再新建）' AFTER `status`, ADD COLUMN `scopes` varchar(512) DEFAULT NULL COMMENT '权限范围，逗号分隔（如 api:push）；NULL/空=历史key全权限' AFTER `expires_at`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
