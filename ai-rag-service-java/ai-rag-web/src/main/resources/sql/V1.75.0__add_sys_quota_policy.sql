-- ============================================================
-- V1.75.0: 文档/存储类配额策略持久化（平台管理员可配置）
--
-- 背景：能力 2 的四个维度（团队 KB 数、单库文档数、单库存储、团队日上传）
--   原先只能在 application.properties 里修改 rag.quota.* 并重启才能生效，
--   平台管理员页面只能只读查看。本脚本提供单行配置，使页面修改即刻生效且重启不丢。
--
-- 生效优先级：本表（若存在）> application.properties 默认值。
-- 约定：id 固定为 1，只存一行；0 表示上限为 0（上传会被拦截），非"不限"。
-- ============================================================
CREATE TABLE IF NOT EXISTS `sys_quota_policy` (
    `id`                      bigint      NOT NULL COMMENT '固定主键，恒为 1',
    `enabled`                 tinyint(1)  NOT NULL DEFAULT 0 COMMENT '配额治理总开关：0=关闭（不检查），1=开启',
    `default_mode`            varchar(16) NOT NULL DEFAULT 'ENFORCE' COMMENT '超限动作：WARN=告警放行，ENFORCE=强制拦截',
    `team_kb_count_limit`     bigint      NOT NULL DEFAULT 50 COMMENT '单团队知识库数量上限',
    `kb_item_count_limit`     bigint      NOT NULL DEFAULT 10000 COMMENT '单知识库文档数上限',
    `kb_storage_bytes_limit`  bigint      NOT NULL DEFAULT 21474836480 COMMENT '单知识库存储字节上限（默认 20GB）',
    `team_daily_upload_limit` bigint      NOT NULL DEFAULT 2000 COMMENT '单团队每日上传次数上限',
    `updated_at`              datetime    DEFAULT NULL,
    `updated_by`              bigint      DEFAULT NULL COMMENT '最后修改人（平台管理员）',
    PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文档/存储类配额策略（平台管理员可配置，单行）';

-- 初始化一行，值与 application.properties 默认口径一致；enabled 保持关闭，不改变既有行为。
INSERT IGNORE INTO `sys_quota_policy`
    (`id`, `enabled`, `default_mode`, `team_kb_count_limit`, `kb_item_count_limit`,
     `kb_storage_bytes_limit`, `team_daily_upload_limit`, `updated_at`)
VALUES
    (1, 0, 'ENFORCE', 50, 10000, 21474836480, 2000, NOW());
