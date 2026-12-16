CREATE TABLE IF NOT EXISTS kb_document_summary (
    id BIGINT NOT NULL,
    item_id BIGINT NOT NULL,
    item_version VARCHAR(32) NULL,
    content_hash VARCHAR(64) NOT NULL,
    summary_schema_version VARCHAR(32) NOT NULL DEFAULT 'v1',
    prompt_version VARCHAR(32) NULL,
    model_id VARCHAR(128) NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'pending',
    generated_summary_json JSON NULL,
    confirmed_summary_json JSON NULL,
    manual_edit_content TEXT NULL,
    confirmed_by BIGINT NULL,
    confirmed_at DATETIME NULL,
    regenerate_requested_at DATETIME NULL,
    warning_code VARCHAR(64) NULL,
    error_summary VARCHAR(512) NULL,
    generated_at DATETIME NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_doc_summary_item (item_id, status),
    UNIQUE KEY uk_doc_summary_version_hash (
        item_id, item_version, content_hash, summary_schema_version, prompt_version, model_id
    )
) COMMENT='文档结构化摘要；摘要生成失败不改变知识对象的 indexed 状态';
