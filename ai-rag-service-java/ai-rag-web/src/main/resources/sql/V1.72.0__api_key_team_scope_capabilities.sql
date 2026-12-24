-- =====================================================
-- V1.72.0__api_key_team_scope_capabilities.sql
-- API Key 团队化 + 细粒度能力 + 知识库白名单（对标 WeKnora 凭证模型）
--
-- 背景：原 kb_api_key 为平台级、仅 api:push 单一 scope，且 MCP 走独立的
--       clientId/clientSecret 换 JWT 体系，两套割裂。现统一为：
--       一套团队级 Key，capabilities 决定能做什么，kb_ids 决定能碰哪些库。
--
-- 约定（向后兼容）：
--   * team_id：所属团队。存量按 user_id 反查 sys_team_member 回填；
--     查不到的历史 key 归到 ID 最小的团队，避免出现无主孤儿 key。
--   * capabilities：细粒度能力，逗号分隔（retrieve/chat/read_items/
--     list_kbs/ingest/ask/read_models/system）。NULL/空 = 全权限放行（存量兼容）。
--   * kb_ids：允许访问的知识库 ID 白名单，逗号分隔。NULL/空 = 全部知识库（存量兼容）。
--   * full_access：1=跳过 capability 校验（存量 key 兼容）；新建 key 恒为 0。
--
-- 不做：不删除旧 scopes 字段（api:push 继续作为 ingest 的别名保留兼容）。
-- 幂等：按 information_schema 判定，用 SET @ddl + PREPARE 条件执行，重复执行安全；
--       数据回填仅在本次真正补列时执行，避免重放时改写后续新建的 key。
-- =====================================================

-- 1) 补列与索引（按第一列判定是否已存在）
SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_api_key'
      AND COLUMN_NAME = 'team_id'
);
SET @just_added = IF(@has_col = 0, 1, 0);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE `kb_api_key` ADD COLUMN `team_id` bigint DEFAULT NULL COMMENT '所属团队ID（团队级密钥）' AFTER `user_id`, ADD COLUMN `capabilities` varchar(512) DEFAULT NULL COMMENT '细粒度能力，逗号分隔；NULL/空=全权限（兼容存量）' AFTER `scopes`, ADD COLUMN `kb_ids` text DEFAULT NULL COMMENT '允许访问的知识库ID白名单，逗号分隔；NULL/空=全部知识库' AFTER `capabilities`, ADD COLUMN `full_access` tinyint NOT NULL DEFAULT 0 COMMENT '是否全量权限：1=跳过能力校验（存量兼容）' AFTER `kb_ids`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_api_key'
      AND INDEX_NAME = 'idx_kb_api_key_team_id'
);
SET @ddl = IF(@has_idx = 0,
    "ALTER TABLE `kb_api_key` ADD KEY `idx_kb_api_key_team_id` (`team_id`)",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2) 存量回填 team_id：按 user_id 反查其所属团队（优先 active，取最小 team_id）
UPDATE `kb_api_key` k
  INNER JOIN (
    SELECT user_id, MIN(team_id) AS team_id
    FROM `sys_team_member`
    WHERE status = 'active'
    GROUP BY user_id
  ) t ON k.user_id = t.user_id
SET k.team_id = t.team_id
WHERE k.team_id IS NULL
  AND @just_added = 1;

-- 仍查不到归属的历史 key（如平台 admin key）：归到 ID 最小的团队，避免孤儿 key
UPDATE `kb_api_key` k
SET k.team_id = (SELECT MIN(team_id) FROM `sys_team_member` WHERE status = 'active')
WHERE k.team_id IS NULL
  AND @just_added = 1;

-- 存量 key 保持全权限，不因新增 capability 字段而失效（仅在本次补列时回填一次）
UPDATE `kb_api_key`
SET full_access = 1
WHERE (capabilities IS NULL OR capabilities = '')
  AND @just_added = 1;
