-- ============================================================
-- V1.30.0 团队组建化：支持用户自建团队、一人加入多个团队
--
-- 设计要点：
-- 1. 团队不再绑定组织架构（部门），而是"用户自建的空间"，
--    可表达"项目组/兴趣组/客户群"等任意语义，命名由用户决定。
-- 2. sys_user.team_id 保留为"默认团队"（兼容旧逻辑），
--    真正的多团队从属关系由 sys_team_member 承载。
-- 3. sys_team 补 owner_id（创建者），创建者自动成为团队 owner 成员。
--
-- 幂等：按 information_schema 判定，用 SET @ddl + PREPARE 条件执行，重复执行安全。
-- 不用 BEGIN...END 过程体（initdb 按分号切分会截断）。
-- ============================================================

-- 1. 团队表补创建人（已存在则跳过）
SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'sys_team'
      AND COLUMN_NAME = 'owner_id'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE `sys_team` ADD COLUMN `owner_id` bigint DEFAULT NULL COMMENT '创建人用户ID' AFTER `description`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2. 用户-团队多对多成员关系表（一人可加入多个团队，一个团队可有多人）
CREATE TABLE IF NOT EXISTS `sys_team_member` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `team_id` bigint NOT NULL COMMENT '团队ID',
  `user_id` bigint NOT NULL COMMENT '用户ID',
  `member_role` varchar(32) NOT NULL DEFAULT 'member' COMMENT '成员角色：owner=创建者/管理员，member=普通成员',
  `status` varchar(32) NOT NULL DEFAULT 'active' COMMENT '状态：active=已加入，left=已退出',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '加入时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_team_member_team_user` (`team_id`, `user_id`),
  KEY `idx_sys_team_member_user_id` (`user_id`),
  KEY `idx_sys_team_member_team_id` (`team_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户-团队关系表（多团队从属）';
