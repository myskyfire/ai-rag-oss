-- ============================================================
-- kb_model 表：模型注册表
-- 设计依据：RAG参数架构重构设计方案.md §6
-- 优先级：P2（本次预留表结构，后续激活完整 CRUD）
-- ============================================================

CREATE TABLE IF NOT EXISTS kb_model (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    model_code VARCHAR(64) NOT NULL COMMENT '模型编码（唯一标识，如 text-embedding-3-large）',
    model_name VARCHAR(128) NOT NULL COMMENT '模型显示名称',
    model_type VARCHAR(32) NOT NULL COMMENT '模型类型: embedding|reranker|llm|file_processing|multimodal|multimodal_embedding',
    provider VARCHAR(64) DEFAULT NULL COMMENT '模型供应商: openai|qwen|huggingface|custom',
    api_url VARCHAR(512) DEFAULT NULL COMMENT '模型 API 地址（覆盖全局配置时使用）',
    api_key_ref VARCHAR(512) DEFAULT NULL COMMENT 'API Key（AES-GCM 密文 ENC: 前缀；兼容历史明文/引用名）',
    default_dimension INT DEFAULT NULL COMMENT '默认向量维度（仅 embedding 类型）',
    max_tokens INT DEFAULT NULL COMMENT '最大 token 数（仅 llm 类型）',
    is_default TINYINT NOT NULL DEFAULT 0 COMMENT '是否默认模型（同类型只有一个默认）',
    is_enabled TINYINT NOT NULL DEFAULT 1 COMMENT '是否启用',
    description VARCHAR(512) DEFAULT NULL COMMENT '模型描述',
    ext_config JSON DEFAULT NULL COMMENT '扩展配置 JSON（如 temperature/top_p 等默认参数）',
    sort_order INT NOT NULL DEFAULT 0 COMMENT '排序序号（升序）',
    created_by BIGINT DEFAULT NULL COMMENT '创建人 ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_kb_model_model_code (model_code),
    KEY idx_kb_model_model_type (model_type),
    KEY idx_kb_model_is_enabled (is_enabled),
    KEY idx_kb_model_sort_order (sort_order)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='模型注册表';
