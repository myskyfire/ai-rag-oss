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
--
-- 幂等：按 information_schema 判定，用 SET @ddl + PREPARE 条件执行，重复执行安全。
-- 注意：后继 V1.71.0 已把唯一键换成 uk_kb_model_scope_source_code，重放时若
--      后者已存在则不再补建 uk_kb_model_scope_code，避免与 V1.71.0 互相拉扯。
-- ============================================================

-- 1) 补归属列（两列同批添加，按第一列判定是否已存在）
SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_model'
      AND COLUMN_NAME = 'team_id'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE `kb_model` ADD COLUMN `team_id` BIGINT NOT NULL DEFAULT 0 COMMENT '归属团队ID：0=全局模型（历史兼容），>0=团队级' AFTER `id`, ADD COLUMN `user_id` BIGINT NOT NULL DEFAULT 0 COMMENT '归属用户ID：0=团队级共享，>0=用户私有' AFTER `team_id`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2) 放宽唯一键：删旧键 uk_kb_model_model_code（存在才删）
SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_model'
      AND INDEX_NAME = 'uk_kb_model_model_code'
);
SET @ddl = IF(@has_idx > 0,
    "ALTER TABLE `kb_model` DROP INDEX `uk_kb_model_model_code`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3) 补唯一键 uk_kb_model_scope_code（不存在、且后继键也不存在时才建）
SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_model'
      AND INDEX_NAME IN ('uk_kb_model_scope_code', 'uk_kb_model_scope_source_code')
);
SET @ddl = IF(@has_idx = 0,
    "ALTER TABLE `kb_model` ADD UNIQUE KEY `uk_kb_model_scope_code` (`team_id`, `user_id`, `model_code`)",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 4) 按 (team_id, model_type) 加速默认模型解析（已存在则跳过）
SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_model'
      AND INDEX_NAME = 'idx_kb_model_scope_type'
);
SET @ddl = IF(@has_idx = 0,
    "ALTER TABLE `kb_model` ADD KEY `idx_kb_model_scope_type` (`team_id`, `model_type`, `is_default`)",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
