-- 团队级审批策略（角色权限体系 V1.4）：把审批开关从全局下沉到团队
-- 设计依据：ai-rag-doc/知识库角色权限体系对标与审批流设计建议.md §6/§7
-- 关键决策：
--   1. 审批默认开启（reviewRequired=true），团队管理员可关闭；
--   2. 存量团队 settings 为 NULL 时按"开启"处理，向前兼容；
--   3. 团队策略只影响"上传判态"，检索侧强制过滤非 published 且 fail-closed，
--      保证任何团队的 in_review 条目都进不了检索。
--
-- 幂等：按 information_schema 判定，用 SET @ddl + PREPARE 条件执行，重复执行安全。

SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'sys_team'
      AND COLUMN_NAME = 'settings'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE `sys_team` ADD COLUMN `settings` varchar(2000) DEFAULT NULL COMMENT '团队级策略 JSON：reviewRequired 审批开关(true/false)，缺省视为 true' AFTER `description`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 审批留痕补充 admin_bypass 动作说明（仅注释，无结构变更）
--   submit|approve|reject|deprecate|archive|restore|admin_bypass
