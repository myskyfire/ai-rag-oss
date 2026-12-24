-- ACL 规则增加冗余 team_id：写入路径已按资源回查归属并校验 owner/admin，
-- 这里冗余落库用于租户物理隔离约束、反向查询与运营排查。
--
-- 幂等：按 information_schema 判定，用 SET @ddl + PREPARE 条件执行，重复执行安全。

-- 1) 补 team_id 列（已存在则跳过）
SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_acl_rule'
      AND COLUMN_NAME = 'team_id'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE kb_acl_rule ADD COLUMN team_id bigint DEFAULT NULL COMMENT '所属团队ID（冗余，租户隔离与反向查询）'",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2) 存量回填（按资源回查归属，重复执行结果一致）
UPDATE kb_acl_rule r
  INNER JOIN kb_knowledge_base k ON r.resource_type = 'kb' AND r.resource_id = k.id
SET r.team_id = k.team_id;

UPDATE kb_acl_rule r
  INNER JOIN kb_item i ON r.resource_type = 'item' AND r.resource_id = i.id
SET r.team_id = i.team_id;

UPDATE kb_acl_rule r
  INNER JOIN kb_faq f ON r.resource_type = 'faq' AND r.resource_id = f.id
SET r.team_id = f.team_id;

-- 3) 冗余索引（已存在则跳过）
SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_acl_rule'
      AND INDEX_NAME = 'idx_kb_acl_rule_team_resource'
);
SET @ddl = IF(@has_idx = 0,
    "ALTER TABLE kb_acl_rule ADD KEY idx_kb_acl_rule_team_resource (team_id, resource_type, resource_id)",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 4) 统一口径：代码实际使用 read/edit/manage，旧注释为 read/write/admin（MODIFY 可重复执行）
ALTER TABLE kb_acl_rule
  MODIFY COLUMN permission_type varchar(32) NOT NULL DEFAULT 'read' COMMENT '权限类型：read/edit/manage';
