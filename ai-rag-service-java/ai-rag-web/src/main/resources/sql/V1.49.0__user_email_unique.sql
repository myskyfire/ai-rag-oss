-- 用户对外身份锚点改为邮箱；内部 ACL / 成员 / 团队主体继续使用不可变的 Long id。
-- 存量空邮箱用带用户 ID 的保留域名占位（RFC 2606 .invalid），保证唯一且不会被误当作真实邮箱。
UPDATE sys_user
SET email = CONCAT(user_name, '-', id, '@placeholder.invalid')
WHERE email IS NULL OR TRIM(email) = '';

ALTER TABLE sys_user
  MODIFY COLUMN email varchar(128) NOT NULL COMMENT '邮箱（对外唯一身份标识，SSO/SCIM 匹配锚点）';

ALTER TABLE sys_user
  ADD UNIQUE KEY uk_sys_user_email (email);

-- user_code 不再强制等于 user_name，可承载工号 / 外部系统 ID。
ALTER TABLE sys_user
  MODIFY COLUMN user_code varchar(64) NOT NULL COMMENT '用户编码/工号（外部系统身份，不再强制等于用户名）';
