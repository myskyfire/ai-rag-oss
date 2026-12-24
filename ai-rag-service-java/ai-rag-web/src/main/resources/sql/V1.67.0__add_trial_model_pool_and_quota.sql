-- ============================================================
-- V1.67.0: 平台试用模型池 + 试用额度配置（混合额度口径）
--
-- 背景：模型分两类来源——团队自带 Key（source=team）与平台试用（source=trial）。
--   平台试用模型由平台管理员统一登记 key 与 Base URL，团队无需自带 Key 即可调用，
--   消耗按团队计入平台试用额度；团队自带 Key 的模型不计平台额度。
--
-- 变更：
--   1) kb_model 增 source 列（team/trial），默认 team 兼容存量；
--   2) sys_trial_quota：按模型类型配置每团队每日/每月 token 上限与超限模式；
--   3) sys_trial_usage：按团队+模型记录每日 token 用量，供统计与限额判断。
--
-- 幂等：按 information_schema 判定，用 SET @ddl + PREPARE 条件执行，重复执行安全。
-- ============================================================

-- 1) 模型来源标记（已存在则跳过）
SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_model'
      AND COLUMN_NAME = 'source'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE `kb_model` ADD COLUMN `source` varchar(16) NOT NULL DEFAULT 'team' COMMENT '模型来源：team=团队自带Key，trial=平台试用' AFTER `user_id`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_model'
      AND INDEX_NAME = 'idx_model_source'
);
SET @ddl = IF(@has_idx = 0,
    "ALTER TABLE `kb_model` ADD INDEX `idx_model_source` (`source`)",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2) 平台试用额度配置（按模型类型，一行一个类型）
CREATE TABLE IF NOT EXISTS `sys_trial_quota` (
    `id`              bigint       NOT NULL COMMENT '主键',
    `model_type`      varchar(32)  NOT NULL COMMENT '模型类型：llm/embedding/reranker/...',
    `daily_token_limit`   bigint   NOT NULL DEFAULT 0 COMMENT '每团队每日 token 上限；0=不限',
    `monthly_token_limit` bigint   NOT NULL DEFAULT 0 COMMENT '每团队每月 token 上限；0=不限',
    `mode`            varchar(16)  NOT NULL DEFAULT 'WARN' COMMENT '超限模式：WARN=告警放行，ENFORCE=强制拦截',
    `enabled`         tinyint(1)   NOT NULL DEFAULT 1 COMMENT '是否启用该类型试用额度',
    `remark`          varchar(255) DEFAULT NULL COMMENT '备注',
    `created_at`      datetime     DEFAULT NULL,
    `updated_at`      datetime     DEFAULT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_trial_quota_type` (`model_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='平台试用额度配置（按模型类型）';

-- 3) 平台试用 token 用量记录（按团队+模型+日期累计，一天一行一模型）
CREATE TABLE IF NOT EXISTS `sys_trial_usage` (
    `id`              bigint       NOT NULL COMMENT '主键',
    `team_id`         bigint       NOT NULL COMMENT '团队 ID（额度按团队计）',
    `model_id`        bigint       NOT NULL COMMENT '试用模型 ID（kb_model.id）',
    `model_type`      varchar(32)  DEFAULT NULL COMMENT '模型类型（冗余便于统计）',
    `usage_date`      date         NOT NULL COMMENT '统计日期',
    `prompt_tokens`   bigint       NOT NULL DEFAULT 0 COMMENT '累计 prompt token',
    `completion_tokens` bigint     NOT NULL DEFAULT 0 COMMENT '累计 completion token',
    `total_tokens`    bigint       NOT NULL DEFAULT 0 COMMENT '累计总 token',
    `call_count`      bigint       NOT NULL DEFAULT 0 COMMENT '调用次数',
    `updated_at`      datetime     DEFAULT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_trial_usage_day` (`team_id`, `model_id`, `usage_date`),
    KEY `idx_trial_usage_team_date` (`team_id`, `usage_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='平台试用 token 用量（按团队+模型+日期）';
