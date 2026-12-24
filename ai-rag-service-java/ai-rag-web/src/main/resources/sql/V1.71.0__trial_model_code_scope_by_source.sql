-- 试用模型池（source=trial）与团队模型池（source=team）使用独立的 model_code 命名空间。
-- 原唯一键 uk_kb_model_scope_code (team_id, user_id, model_code) 不含 source，
-- 而 trial 模型写死 (team_id=0, user_id=0)，与历史 team 模型的 (0,0) 记录共用命名空间，
-- 导致 trial 新增模型被 team 池同名 code 误判为重复、无法入库。
--
-- 升级后：同名 code 可分别存在于不同 source（trial / team 各一份）。
-- 幂等保护：旧键存在才删、新键不存在才建；建唯一键时若存在 (team_id,user_id,source,model_code)
-- 重复会直接失败并回滚，需人工清理冲突数据后再升级（经核查当前库无此类冲突）。
-- 写法遵循本目录范式：用 SET @ddl + PREPARE 条件执行，避免 BEGIN...END 被分号截断。

-- 1) 删除旧唯一键（存在才删）
SET @old_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_model'
      AND INDEX_NAME = 'uk_kb_model_scope_code'
);
SET @ddl = IF(@old_idx > 0,
    "ALTER TABLE `kb_model` DROP INDEX `uk_kb_model_scope_code`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2) 新建按来源区分的新唯一键（不存在才建）
SET @new_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_model'
      AND INDEX_NAME = 'uk_kb_model_scope_source_code'
);
SET @ddl = IF(@new_idx = 0,
    "ALTER TABLE `kb_model` ADD UNIQUE KEY `uk_kb_model_scope_source_code` (`team_id`, `user_id`, `source`, `model_code`)",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
