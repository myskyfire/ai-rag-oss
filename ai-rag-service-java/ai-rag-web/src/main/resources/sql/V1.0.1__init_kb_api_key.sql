-- =====================================================
-- V1.0.1__init_kb_api_key.sql
-- API Key 管理表（MySQL 8.0+）
--
-- 用途：外部系统通过 API Key 访问 RAG 平台（MCP / HTTP 开放接口）。
-- 设计依据：RAG API Key 最小权限接入设计方案.md
--
-- 注意：api_key 列存的是哈希值，不是明文；仅创建时返回一次明文。
-- =====================================================

CREATE TABLE IF NOT EXISTS `kb_api_key` (
  `id` bigint NOT NULL COMMENT '主键（雪花ID）',
  `name` varchar(128) NOT NULL COMMENT 'API Key 名称（便于识别）',
  `api_key` varchar(256) NOT NULL COMMENT '加密后的 API Key 值（哈希存储）',
  `prefix` varchar(32) DEFAULT NULL COMMENT 'API Key 前缀，用于列表展示（如 sk-rag-xxx）',
  `user_id` bigint DEFAULT NULL COMMENT '关联用户ID',
  `status` varchar(32) NOT NULL DEFAULT 'active' COMMENT '状态：active/revoked',
  `last_used_at` datetime DEFAULT NULL COMMENT '最近使用时间',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_kb_api_key_api_key` (`api_key`),
  KEY `idx_kb_api_key_user_id` (`user_id`),
  KEY `idx_kb_api_key_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='API 密钥表';
