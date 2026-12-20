-- 出站 Webhook 团队级数据隔离（V1.74）
-- 背景：V1.60 设计为全局配置，但管理接口是 isTeamAdmin（团队级），数据未隔离。
-- 本迁移给订阅表与死信表补 team_id，实现"团队管理员只看/改本团队"：
--   1. team_id IS NULL 视为平台级全局订阅，兼容历史数据（老订阅跨团队可见、可管）。
--   2. 平台 admin（scopeTeamId=null）跨团队可见/可管；团队 admin 仅限本团队。
--   3. 事件投递仍按 event_types 全局匹配所有启用订阅（事件多为异步/定时发布，无登录态），
--      团队隔离只作用于管理面，不改变投递语义。

ALTER TABLE webhook_subscription
    ADD COLUMN team_id BIGINT NULL COMMENT '所属团队ID(NULL=平台级全局订阅)' AFTER subscription_id,
    ADD KEY idx_webhook_sub_team (team_id);

ALTER TABLE webhook_delivery_dead_letter
    ADD COLUMN team_id BIGINT NULL COMMENT '所属团队ID(冗余自 subscription_id，便于按团队过滤)' AFTER subscription_id,
    ADD KEY idx_webhook_dl_team (team_id);
