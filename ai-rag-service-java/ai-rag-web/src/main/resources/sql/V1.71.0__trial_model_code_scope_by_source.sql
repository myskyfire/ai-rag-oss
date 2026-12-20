-- 试用模型池（source=trial）与团队模型池（source=team）使用独立的 model_code 命名空间。
-- 原唯一键 uk_kb_model_scope_code (team_id, user_id, model_code) 不含 source，
-- 而 trial 模型写死 (team_id=0, user_id=0)，与历史 team 模型的 (0,0) 记录共用命名空间，
-- 导致 trial 新增模型被 team 池同名 code 误判为重复、无法入库。
--
-- 升级后：同名 code 可分别存在于不同 source（trial / team 各一份）。
-- 幂等保护：MySQL 建唯一键时若存在 (team_id,user_id,source,model_code) 重复会直接失败并回滚，
-- 需人工清理冲突数据后再升级（经核查当前库无此类冲突）。
ALTER TABLE `kb_model`
  DROP INDEX `uk_kb_model_scope_code`,
  ADD UNIQUE KEY `uk_kb_model_scope_source_code` (`team_id`, `user_id`, `source`, `model_code`);
