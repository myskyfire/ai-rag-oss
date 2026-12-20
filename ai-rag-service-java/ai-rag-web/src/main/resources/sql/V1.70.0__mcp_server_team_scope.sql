-- ============================================================================
-- V1.70.0 外部 MCP Server 收敛为团队级配置
--
-- 背景：
--   external_mcp_server 原为全局单例配置（无 team_id），所有团队共用同一批
--   外部工具。多团队Workspace下这会造成：A 团队接入的外部工具出现在 B 团队的
--   Chat 工具集里，既不符隔离预期，也无法让各团队接自己的业务系统。
--   本脚本为其加 team_id，改为团队级配置（与 kb_data_source 同一归属模型）。
--
-- 幂等说明：
--   表不存在 -> 直接建带 team_id 的完整表；
--   表已存在 -> 条件 ALTER 补列 + 唯一键改复合键。
--   写法遵循本目录范式：用 SET @ddl + PREPARE，避免CREATE PROCEDURE被分号截断；
--   DDL 字符串用双引号包裹，内部 COMMENT 单引号无需转义。
-- ============================================================================

-- 1) 表不存在时直接建完整表（新环境）
SET @tbl_exists = (
    SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'external_mcp_server'
);
SET @ddl = IF(@tbl_exists = 0,
    "CREATE TABLE external_mcp_server (
        id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
        team_id BIGINT NOT NULL COMMENT '所属团队ID(团队级隔离)',
        server_id VARCHAR(64) NOT NULL COMMENT '对外唯一标识(UUID)',
        name VARCHAR(128) NOT NULL COMMENT '显示名称',
        url VARCHAR(512) NOT NULL COMMENT 'Streamable HTTP endpoint',
        auth_header VARCHAR(64) DEFAULT NULL COMMENT '鉴权header名',
        auth_value_cipher TEXT DEFAULT NULL COMMENT '鉴权header值密文(ENC:前缀)',
        is_active TINYINT NOT NULL DEFAULT 1 COMMENT '是否启用: 0否/1是',
        timeout_ms INT NOT NULL DEFAULT 10000 COMMENT '请求超时(毫秒)',
        last_status VARCHAR(16) NOT NULL DEFAULT 'unknown' COMMENT '最近连接状态',
        last_error VARCHAR(512) DEFAULT NULL COMMENT '最近连接错误',
        last_checked_at DATETIME DEFAULT NULL COMMENT '最近连接检查时间',
        created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
        updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
        PRIMARY KEY (id),
        UNIQUE KEY uk_mcp_team_server (team_id, server_id),
        KEY idx_mcp_team_active (team_id, is_active)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='外部MCP Server配置(团队级)'",
    "SELECT 1");
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2) 表已存在但缺 team_id 时补列（存量环境）
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'external_mcp_server'
      AND COLUMN_NAME = 'team_id'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE external_mcp_server
        ADD COLUMN team_id BIGINT NOT NULL DEFAULT 0 COMMENT '所属团队ID(团队级隔离)' AFTER id,
        DROP INDEX uk_external_mcp_server_id,
        ADD UNIQUE KEY uk_mcp_team_server (team_id, server_id),
        ADD KEY idx_mcp_team_active (team_id, is_active)",
    "SELECT 1");
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
