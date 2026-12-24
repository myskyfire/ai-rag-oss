-- 用户对外身份锚点改为邮箱；内部 ACL / 成员 / 团队主体继续使用不可变的 Long id。
-- 存量空邮箱用带用户 ID 的保留域名占位（RFC 2606 .invalid），保证唯一且不会被误当作真实邮箱。
--
-- 幂等：UPDATE / MODIFY 可重复执行；唯一键按 information_schema 判定后条件创建。

-- 1) 空邮箱占位回填（重复执行无副作用：已占位的不再为空）
UPDATE sys_user
SET email = CONCAT(user_name, '-', id, '@placeholder.invalid')
WHERE email IS NULL OR TRIM(email) = '';

-- 2) 列约束调整（MODIFY 可重复执行）
ALTER TABLE sys_user
  MODIFY COLUMN email varchar(128) NOT NULL COMMENT '邮箱（对外唯一身份标识，SSO/SCIM 匹配锚点）';

-- user_code 不再强制等于 user_name，可承载工号 / 外部系统 ID。
ALTER TABLE sys_user
  MODIFY COLUMN user_code varchar(64) NOT NULL COMMENT '用户编码/工号（外部系统身份，不再强制等于用户名）';

-- 3) 邮箱唯一键（已存在则跳过）
SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'sys_user'
      AND INDEX_NAME = 'uk_sys_user_email'
);
SET @ddl = IF(@has_idx = 0,
    "ALTER TABLE sys_user ADD UNIQUE KEY uk_sys_user_email (email)",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
