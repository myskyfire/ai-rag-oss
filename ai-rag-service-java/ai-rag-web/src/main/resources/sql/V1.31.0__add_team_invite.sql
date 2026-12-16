-- ============================================================
-- V1.31.0 团队邀请制：团队不公开列出，成员生成邀请码邀请他人加入
--
-- 设计要点：
-- 1. 移除「全部团队」发现入口：团队只能通过他人邀请（邀请码）加入。
-- 2. 邀请码由团队成员生成，可设有效期与使用次数上限。
-- 3. 当前无真实用户体系（登录 admin 的 userId=0），邀请码不绑定被邀请人，
--    谁持有邀请码谁即可加入；接入真实用户体系后可再加定向邀请字段。
-- ============================================================

CREATE TABLE IF NOT EXISTS `sys_team_invite` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `team_id` bigint NOT NULL COMMENT '团队ID',
  `invite_code` varchar(64) NOT NULL COMMENT '邀请码（大写字母+数字，全局唯一）',
  `created_by` bigint NOT NULL COMMENT '生成邀请码的用户ID',
  `max_uses` int NOT NULL DEFAULT 0 COMMENT '最大使用次数，0=不限',
  `used_count` int NOT NULL DEFAULT 0 COMMENT '已使用次数',
  `expire_at` datetime DEFAULT NULL COMMENT '过期时间，NULL=永不过期',
  `status` varchar(32) NOT NULL DEFAULT 'active' COMMENT '状态：active=可用，disabled=已停用',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '生成时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_team_invite_code` (`invite_code`),
  KEY `idx_sys_team_invite_team_id` (`team_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='团队邀请码表';
