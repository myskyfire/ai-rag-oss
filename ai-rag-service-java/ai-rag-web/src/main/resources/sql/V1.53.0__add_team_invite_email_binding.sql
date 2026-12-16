-- 邀请码绑定邮箱（防滥用）：可限定仅指定邮箱/邮箱域名持有者使用。
-- 两个字段都为空时保持存量行为（谁持码谁加入），零数据迁移。
ALTER TABLE `sys_team_invite`
  ADD COLUMN `allowed_email` varchar(128) DEFAULT NULL COMMENT '限定邮箱（精确匹配，小写；NULL=不限）',
  ADD COLUMN `allowed_email_domain` varchar(128) DEFAULT NULL COMMENT '限定邮箱域名（如 company.com；NULL=不限）';
