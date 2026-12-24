-- ============================================================================
-- V1.81.0 条目 / FAQ / 分片归属字段回填（team_id / owner_id / created_by）
--
-- 背景：
--   旧版本创建链路从未把知识库所属团队与创建人写入冗余归属字段：
--     - kb_item.team_id 恒为 NULL（仅上传链路写了 owner_id/created_by）；
--     - kb_faq.team_id / owner_id 恒为 NULL，created_by 亦未由用例层写入；
--     - kb_item_chunk.team_id 恒为 NULL（Python 写入时写死 None）。
--   审批工作台的待审 / 待删列表按自身 team_id 过滤，团队管理员因此恒查不到数据；
--   工单收件人兜底、检索 teamIds 过滤也依赖这些冗余字段。
--
-- 本脚本做什么：
--   1) kb_item：team_id 回填为所属知识库的 team_id；owner_id / created_by 缺失时
--      先取另一方，再回落到知识库的创建人 / 负责人；
--   2) kb_faq：同上口径回填 team_id / owner_id / created_by；
--   3) kb_item_chunk：team_id 回填为所属知识库的 team_id。
--
-- 幂等性：
--   仅更新缺失（IS NULL）的记录，重复执行不会改写已有值；
--   归属无法从知识库推断的孤儿记录保持原样，由下方校验查询列出。
--
-- 说明：
--   本脚本只做存量数据一次性回填；新建/更新链路已由代码在写入时直接落库。
--   后续不再保留为 NULL 的兼容逻辑（系统未上线，不为此降级）。
-- ============================================================================

-- 1) kb_item 团队归属：按 kb_id 取知识库所属团队
UPDATE kb_item ki
INNER JOIN kb_knowledge_base kb ON kb.id = ki.kb_id
SET ki.team_id = kb.team_id
WHERE ki.team_id IS NULL
  AND kb.team_id IS NOT NULL;

-- 2) kb_item 责任人 / 创建人：缺失时先取另一方，再回落到知识库归属人
UPDATE kb_item ki
INNER JOIN kb_knowledge_base kb ON kb.id = ki.kb_id
SET ki.owner_id = COALESCE(ki.owner_id, ki.created_by, kb.owner_id, kb.created_by),
    ki.created_by = COALESCE(ki.created_by, ki.owner_id, kb.created_by, kb.owner_id)
WHERE ki.owner_id IS NULL
   OR ki.created_by IS NULL;

-- 3) kb_faq 团队 / 责任人 / 创建人归属
UPDATE kb_faq f
INNER JOIN kb_knowledge_base kb ON kb.id = f.kb_id
SET f.team_id = COALESCE(f.team_id, kb.team_id),
    f.owner_id = COALESCE(f.owner_id, f.created_by, kb.owner_id, kb.created_by),
    f.created_by = COALESCE(f.created_by, f.owner_id, kb.created_by, kb.owner_id)
WHERE f.team_id IS NULL
   OR f.owner_id IS NULL
   OR f.created_by IS NULL;

-- 4) kb_item_chunk 团队归属：按 kb_id 取知识库所属团队
UPDATE kb_item_chunk c
INNER JOIN kb_knowledge_base kb ON kb.id = c.kb_id
SET c.team_id = kb.team_id
WHERE c.team_id IS NULL
  AND kb.team_id IS NOT NULL;

-- ---------------------------------------------------------------------------
-- 校验查询：以下三项执行后均应为 0 行；若 > 0 说明存在无法推断归属的数据
-- （或知识库自身 team_id 缺失），需人工确认后再处理。
-- ---------------------------------------------------------------------------

-- A. 条目归属仍缺失（team_id / owner_id / created_by）且所属知识库有值可回填的
SELECT 'kb_item' AS table_name, ki.id AS id
FROM kb_item ki
LEFT JOIN kb_knowledge_base kb ON kb.id = ki.kb_id
WHERE ki.team_id IS NULL
  AND kb.team_id IS NOT NULL;

SELECT 'kb_item_owner' AS table_name, ki.id AS id
FROM kb_item ki
LEFT JOIN kb_knowledge_base kb ON kb.id = ki.kb_id
WHERE (ki.owner_id IS NULL OR ki.created_by IS NULL)
  AND (kb.owner_id IS NOT NULL OR kb.created_by IS NOT NULL);

-- B. FAQ 归属仍缺失且所属知识库有值可回填的
SELECT 'kb_faq' AS table_name, f.id AS id
FROM kb_faq f
LEFT JOIN kb_knowledge_base kb ON kb.id = f.kb_id
WHERE (f.team_id IS NULL OR f.owner_id IS NULL OR f.created_by IS NULL)
  AND (kb.team_id IS NOT NULL OR kb.owner_id IS NOT NULL OR kb.created_by IS NOT NULL);

-- C. 分片团队归属仍缺失且所属知识库有团队归属的
SELECT 'kb_item_chunk' AS table_name, c.id AS id
FROM kb_item_chunk c
LEFT JOIN kb_knowledge_base kb ON kb.id = c.kb_id
WHERE c.team_id IS NULL
  AND kb.team_id IS NOT NULL;
