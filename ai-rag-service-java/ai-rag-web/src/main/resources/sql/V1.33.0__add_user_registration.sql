-- ============================================================
-- V1.33.0 用户自助注册：为 sys_user 增加密码字段
--
-- 设计要点：
-- 1. 系统此前仅支持配置文件的单一 admin 账号登录，sys_user 表为空且无密码字段。
--    本脚本为自助注册用户增加 password_hash（PBKDF2WithHmacSHA256，格式：
--    pbkdf2$<iterations>$<saltBase64>$<hashBase64>），不存明文。
-- 2. user_code / user_name 注册时填入同一登录名，display_name 默认同登录名。
-- 3. 注册用户自动创建个人团队（sys_team + sys_team_member owner），
--    sys_user.team_id 指向该团队，作为其默认团队。
-- 4. 保留配置 admin（user_id=0）不变，与数据库用户并存。
--
-- 幂等：按 information_schema 判定，用 SET @ddl + PREPARE 条件执行，重复执行安全。
-- ============================================================

-- 1) 补密码列（已存在则跳过）
SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'sys_user'
      AND COLUMN_NAME = 'password_hash'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE `sys_user` ADD COLUMN `password_hash` varchar(256) DEFAULT NULL COMMENT '密码哈希（PBKDF2，pbkdf2$iterations$salt$hash）；NULL=无本地密码（如外部账号）' AFTER `user_name`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2) user_name 作为登录名需要唯一，防止重名账号（唯一键已存在则跳过）
SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'sys_user'
      AND INDEX_NAME = 'uk_sys_user_user_name'
);
SET @ddl = IF(@has_idx = 0,
    "ALTER TABLE `sys_user` ADD UNIQUE KEY `uk_sys_user_user_name` (`user_name`)",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
