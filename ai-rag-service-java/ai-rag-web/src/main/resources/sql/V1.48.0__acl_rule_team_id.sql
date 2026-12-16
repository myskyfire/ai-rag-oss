-- ACL 规则增加冗余 team_id：写入路径已按资源回查归属并校验 owner/admin，
-- 这里冗余落库用于租户物理隔离约束、反向查询与运营排查。
ALTER TABLE kb_acl_rule
  ADD COLUMN team_id bigint DEFAULT NULL COMMENT '所属团队ID（冗余，租户隔离与反向查询）';

UPDATE kb_acl_rule r
  INNER JOIN kb_knowledge_base k ON r.resource_type = 'kb' AND r.resource_id = k.id
SET r.team_id = k.team_id;

UPDATE kb_acl_rule r
  INNER JOIN kb_item i ON r.resource_type = 'item' AND r.resource_id = i.id
SET r.team_id = i.team_id;

UPDATE kb_acl_rule r
  INNER JOIN kb_faq f ON r.resource_type = 'faq' AND r.resource_id = f.id
SET r.team_id = f.team_id;

ALTER TABLE kb_acl_rule
  ADD KEY idx_kb_acl_rule_team_resource (team_id, resource_type, resource_id);

-- 统一口径：代码实际使用 read/edit/manage，旧注释为 read/write/admin。
ALTER TABLE kb_acl_rule
  MODIFY COLUMN permission_type varchar(32) NOT NULL DEFAULT 'read' COMMENT '权限类型：read/edit/manage';
