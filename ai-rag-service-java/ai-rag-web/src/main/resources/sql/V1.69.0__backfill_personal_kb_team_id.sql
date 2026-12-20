-- ============================================================================
-- V1.69.0 个人知识库归属回填（个人空间 = 注册时自动创建的个人团队）
--
-- 背景：
--   旧版本创建个人知识库（kb_type='personal'）时不绑定团队（team_id=NULL），
--   个人空间游离在团队 RBAC 体系之外，导致"在团队里建个人库"等归属混乱。
--   新模型：个人知识库必须属于创建者的个人空间（sys_user.team_id），
--   与个人团队共用同一套角色判定，权限来源单一化。
--
-- 本脚本做什么：
--   把存量 kb_type='personal' AND team_id IS NULL 的知识库，
--   按 owner_id -> sys_user.team_id 回填其归属个人空间。
--
-- 幂等性：
--   仅更新 team_id IS NULL 的记录，重复执行不会二次改写；
--   已有 team_id 的个人库（含手工修正过的）不受影响。
--
-- 例外数据（不自动处理，需人工确认）：
--   owner 不存在、或 owner 未初始化个人空间（sys_user.team_id 为空）的孤儿库——
--   这类记录无法推断归属，保持 team_id=NULL，用下方 SELECT 列出后人工处置，
--   绝不猜测归属（避免把个人库挂到错误团队造成越权）。
-- ============================================================================

-- 1) 回填：owner 存在且有个人空间的个人库
UPDATE kb_knowledge_base kb
INNER JOIN sys_user u ON u.id = kb.owner_id
SET kb.team_id = u.team_id
WHERE kb.kb_type = 'personal'
  AND kb.team_id IS NULL
  AND u.team_id IS NOT NULL;

-- 2) 校验查询：执行后应为 0 行。若 > 0，说明有孤儿个人库需人工处理：
--    先确认 owner 是否应为有效用户；若是，检查其 sys_user.team_id 是否需要补建个人团队。
SELECT kb.id, kb.kb_code, kb.kb_name, kb.owner_id
FROM kb_knowledge_base kb
LEFT JOIN sys_user u ON u.id = kb.owner_id
WHERE kb.kb_type = 'personal'
  AND kb.team_id IS NULL
  AND (u.id IS NULL OR u.team_id IS NULL);
