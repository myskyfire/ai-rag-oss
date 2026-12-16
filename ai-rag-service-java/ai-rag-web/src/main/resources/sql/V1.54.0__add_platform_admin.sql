-- 平台超级管理员独立标记：与团队 RBAC（OWNER/ADMIN/MEMBER/VIEWER）正交，
-- 不受任何团队级开关连坐。超管判定以本字段为准，操作全程强制审计。
ALTER TABLE `sys_user`
  ADD COLUMN `is_platform_admin` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '平台超级管理员标记：1=超管（独立于团队RBAC，全量审计）';

-- 存量 admin 兼容：登录身份 role=admin 仍视为超管（回退链路），本字段显式置 1 时恒为超管。
