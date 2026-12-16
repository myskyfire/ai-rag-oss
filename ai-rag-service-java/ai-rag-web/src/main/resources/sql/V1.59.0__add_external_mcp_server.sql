-- 外部 MCP Server 配置表（二开扩展体系 L3 侧载：本项目作为 MCP client 挂载社区外部工具）
-- 设计要点：
--   1. 全局配置（非按 user 隔离），仅管理员维护，影响所有用户的 Chatbot 工具集。
--   2. auth_value_cipher 用 AES-GCM 加密后落库（ENC: 前缀），明文不落库、查询不回显。
--   3. is_active 控制是否纳入工具聚合；last_status/last_error 记录最近连接诊断。
--   4. server_id 为 UUID 对外标识（避免暴露自增主键），更新/删除按 server_id 操作。

CREATE TABLE IF NOT EXISTS external_mcp_server (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    server_id VARCHAR(64) NOT NULL COMMENT '对外唯一标识(UUID)',
    name VARCHAR(128) NOT NULL COMMENT '显示名称',
    url VARCHAR(512) NOT NULL COMMENT 'Streamable HTTP endpoint',
    auth_header VARCHAR(64) DEFAULT NULL COMMENT '鉴权 header 名(如 Authorization/X-Api-Key)',
    auth_value_cipher TEXT DEFAULT NULL COMMENT '鉴权 header 值密文(ENC: 前缀)',
    is_active TINYINT NOT NULL DEFAULT 1 COMMENT '是否启用: 0 否 / 1 是',
    timeout_ms INT NOT NULL DEFAULT 10000 COMMENT '请求超时(毫秒)',
    last_status VARCHAR(16) NOT NULL DEFAULT 'unknown' COMMENT '最近连接状态: unknown/connected/failed',
    last_error VARCHAR(512) DEFAULT NULL COMMENT '最近连接错误(已截断)',
    last_checked_at DATETIME DEFAULT NULL COMMENT '最近连接检查时间',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_external_mcp_server_id (server_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='外部MCP Server配置(L3侧载)';
