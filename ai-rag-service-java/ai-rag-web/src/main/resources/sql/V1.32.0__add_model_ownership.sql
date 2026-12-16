-- ============================================================
-- V1.32.0 模型归属隔离：模型与 API Key 按团队/用户隔离，团队间不共用凭证
--
-- 设计要点：
-- 1. kb_model 增加 team_id / user_id 归属字段：
--    - team_id = 0 且 user_id = 0 表示「全局模型」（历史数据默认归此类，保证向后兼容）；
--    - team_id > 0 且 user_id = 0 表示「团队级模型」，团队内成员共用；
--    - user_id > 0 表示「用户私有模型」，优先级最高。
-- 2. 唯一键从 model_code 改为 (team_id, user_id, model_code)：
--    允许不同团队配置同名模型（如各自配一份 qwen 的 API Key），互不共用凭证。
-- 3. 运行时解析优先级：用户私有 > 团队级 > 全局回退。
--    全局回退确保 admin 单用户场景和已有数据继续工作。
-- ============================================================

ALTER TABLE `kb_model`
  ADD COLUMN `team_id` BIGINT NOT NULL DEFAULT 0 COMMENT '归属团队ID：0=全局模型（历史兼容），>0=团队级' AFTER `id`,
  ADD COLUMN `user_id` BIGINT NOT NULL DEFAULT 0 COMMENT '归属用户ID：0=团队级共享，>0=用户私有' AFTER `team_id`;

-- 放宽唯一键：同名 model_code 允许在不同 (team_id, user_id) 下各存一份（各自独立 API Key）
ALTER TABLE `kb_model` DROP INDEX `uk_kb_model_model_code`;
ALTER TABLE `kb_model` ADD UNIQUE KEY `uk_kb_model_scope_code` (`team_id`, `user_id`, `model_code`);

-- 按 (team_id, model_type) 加速默认模型解析
ALTER TABLE `kb_model` ADD KEY `idx_kb_model_scope_type` (`team_id`, `model_type`, `is_default`);
