-- 团队级 S3 兼容存储后端配置（每团队可选一行；未配置走全局默认后端）
-- 借鉴 WeKnora 的 storage_backends 思路，收敛到 S3 兼容协议 + 团队级粒度。
-- endpoint/ak/sk/bucket/path_prefix 由团队管理员配置；ak/sk 以 ApiKeyResolver 的
-- AES-GCM 密文落库（ENC: 前缀），读取时由 Java 侧解密后构造 S3 client。
-- 该环境未启用 Flyway，部署时需手工执行本脚本。

CREATE TABLE IF NOT EXISTS sys_team_storage_backend (
    team_id       BIGINT       NOT NULL COMMENT '团队ID（主键，一团队一行）',
    endpoint      VARCHAR(512) NOT NULL COMMENT 'S3 API endpoint，含协议与端口',
    access_key    VARCHAR(1024) NOT NULL COMMENT 'Access Key（AES-GCM 密文）',
    secret_key    VARCHAR(1024) NOT NULL COMMENT 'Secret Key（AES-GCM 密文）',
    bucket        VARCHAR(255) NOT NULL COMMENT 'Bucket 名称',
    path_prefix   VARCHAR(512) DEFAULT '' COMMENT '对象键前缀（可选，相对路径）',
    region        VARCHAR(128) DEFAULT '' COMMENT '区域（可选，S3 兼容服务多不用）',
    enabled       TINYINT      NOT NULL DEFAULT 1 COMMENT '1=启用 0=停用（停用即回落默认后端）',
    updated_by    BIGINT       DEFAULT NULL COMMENT '最后更新人',
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (team_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='团队级 S3 存储后端配置';
