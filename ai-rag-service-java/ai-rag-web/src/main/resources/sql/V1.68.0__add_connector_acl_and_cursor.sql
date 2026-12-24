-- ============================================================
-- V1.68.0: Connector 抽象层 —— 文档级 ACL + 增量游标 + 身份映射
--
-- 背景：多源接入底座的"权限继承"底线。接外部源（共享盘/飞书文档）时，
--   源端 ACL 必须随文档入库并在检索时做文档级过滤，杜绝无权限文档暴露。
--
-- 变更：
--   1) kb_data_source 增 sync_cursor 列：增量同步水位游标；
--   2) kb_item 增 acl_json 列：文档级 ACL（inherit/public/restricted）；
--   3) external_identity_map：源端用户/组 ID → 平台身份映射（个人级为主，组级补充）。
--
-- 身份映射决策（2026-12-18）：个人级精确映射一步到位，组级作为补充；
--   未映射一律 fail-closed（检索视为不匹配）。
--
-- 幂等：按 information_schema 判定，用 SET @ddl + PREPARE 条件执行，重复执行安全。
-- ============================================================

-- 1) 数据源增量游标（已存在则跳过）
SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_data_source'
      AND COLUMN_NAME = 'sync_cursor'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE `kb_data_source` ADD COLUMN `sync_cursor` json DEFAULT NULL COMMENT '增量同步游标：next_cursor/水位时间等' AFTER `last_sync_at`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2) 文档级 ACL（已存在则跳过）
SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item'
      AND COLUMN_NAME = 'acl_json'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE `kb_item` ADD COLUMN `acl_json` json DEFAULT NULL COMMENT '文档级ACL：inherit/public/restricted + allow/deny 用户组（外部ID）' AFTER `visibility_scope`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3) 外部身份映射表（个人级 user 为主，group 补充）
CREATE TABLE IF NOT EXISTS `external_identity_map` (
    `id`            bigint       NOT NULL COMMENT '主键',
    `source_type`   varchar(32)  NOT NULL COMMENT '连接器 type：feishu/confluence/...',
    `identity_type` varchar(16)  NOT NULL COMMENT 'user=用户级主映射 / group=组级补充映射',
    `external_id`   varchar(256) NOT NULL COMMENT '源系统用户或组的外部ID',
    `platform_id`   bigint       DEFAULT NULL COMMENT '映射到的平台 user_id 或 team_id；NULL=未映射(fail-closed)',
    `display_name`  varchar(256) DEFAULT NULL COMMENT '源端显示名，便于管理端核对',
    `auto_matched`  tinyint(1)   NOT NULL DEFAULT 0 COMMENT '是否由邮箱/手机号自动匹配，需人工复核',
    `created_at`    datetime     DEFAULT NULL,
    `updated_at`    datetime     DEFAULT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_src_identity` (`source_type`, `identity_type`, `external_id`),
    KEY `idx_platform_id` (`platform_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='源系统身份到平台身份映射（个人级精确映射为主）';
