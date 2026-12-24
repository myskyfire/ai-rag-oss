-- 出站 Webhook 团队级数据隔离（V1.74）
-- 背景：V1.60 设计为全局配置，但管理接口是 isTeamAdmin（团队级），数据未隔离。
-- 本迁移给订阅表与死信表补 team_id，实现"团队管理员只看/改本团队"：
--   1. team_id IS NULL 视为平台级全局订阅，兼容历史数据（老订阅跨团队可见、可管）。
--   2. 平台 admin（scopeTeamId=null）跨团队可见/可管；团队 admin 仅限本团队。
--   3. 事件投递仍按 event_types 全局匹配所有启用订阅（事件多为异步/定时发布，无登录态），
--      团队隔离只作用于管理面，不改变投递语义。
--
-- 幂等：按 information_schema 判定，用 SET @ddl + PREPARE 条件执行，重复执行安全。

-- 1) 订阅表补 team_id（已存在则跳过）
SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'webhook_subscription'
      AND COLUMN_NAME = 'team_id'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE webhook_subscription ADD COLUMN team_id BIGINT NULL COMMENT '所属团队ID(NULL=平台级全局订阅)' AFTER subscription_id",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'webhook_subscription'
      AND INDEX_NAME = 'idx_webhook_sub_team'
);
SET @ddl = IF(@has_idx = 0,
    "ALTER TABLE webhook_subscription ADD KEY idx_webhook_sub_team (team_id)",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2) 死信表补 team_id（已存在则跳过）
SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'webhook_delivery_dead_letter'
      AND COLUMN_NAME = 'team_id'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE webhook_delivery_dead_letter ADD COLUMN team_id BIGINT NULL COMMENT '所属团队ID(冗余自 subscription_id，便于按团队过滤)' AFTER subscription_id",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'webhook_delivery_dead_letter'
      AND INDEX_NAME = 'idx_webhook_dl_team'
);
SET @ddl = IF(@has_idx = 0,
    "ALTER TABLE webhook_delivery_dead_letter ADD KEY idx_webhook_dl_team (team_id)",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
