-- V1.10.0__add_structured_source_grant.sql
-- 已登记结构化来源的发布授权（替代原 rag.structured-sources.registrations 静态配置）。
-- 授权关系落库后，新增/变更接入方无需改配置、无需重启；由管理员通过受控接口维护。
CREATE TABLE IF NOT EXISTS kb_structured_source_grant (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    system_id VARCHAR(128) NOT NULL COMMENT '已认证的上游系统标识（须在跨系统白名单内）',
    source_type VARCHAR(64) NOT NULL COMMENT '已登记来源类型（如 prd）',
    kb_code VARCHAR(128) NOT NULL COMMENT '目标知识库编码（全局唯一）',
    template_id VARCHAR(128) NOT NULL COMMENT '模板标识（如 points-prd-json）',
    template_version VARCHAR(64) NOT NULL COMMENT '模板精确版本',
    input_format VARCHAR(128) NOT NULL COMMENT '模板允许的输入格式',
    source_namespace VARCHAR(64) NOT NULL COMMENT '服务端派生的声明图命名空间',
    source_ref_prefix VARCHAR(512) NOT NULL DEFAULT '' COMMENT '上游 sourceRef 前缀约束；空表示不约束',
    enabled TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否启用',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_structured_source_grant (system_id, source_type, kb_code, template_id, template_version, input_format),
    KEY idx_structured_source_grant_kb (kb_code, enabled)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='结构化来源发布授权';
