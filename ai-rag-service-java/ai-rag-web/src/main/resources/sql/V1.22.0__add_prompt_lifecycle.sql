-- V1.22.0: 在线问答 Prompt 生命周期（默认仍走内置安全 fallback）
CREATE TABLE IF NOT EXISTS kb_prompt_template (
 id bigint NOT NULL, prompt_key varchar(64) NOT NULL, purpose varchar(32) NOT NULL, kb_id bigint DEFAULT NULL,
 status varchar(32) NOT NULL DEFAULT 'draft', created_by bigint DEFAULT NULL, created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(id), UNIQUE KEY uk_prompt_template_scope(prompt_key,purpose,kb_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Prompt 模板';
CREATE TABLE IF NOT EXISTS kb_prompt_version (
 id bigint NOT NULL, template_id bigint NOT NULL, version_no int NOT NULL, content text NOT NULL, variable_schema_json json DEFAULT NULL,
 content_hash varchar(128) NOT NULL, validation_status varchar(32) NOT NULL DEFAULT 'draft', change_reason varchar(512) DEFAULT NULL, created_by bigint DEFAULT NULL, created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(id), UNIQUE KEY uk_prompt_version(template_id,version_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Prompt 不可变版本';
CREATE TABLE IF NOT EXISTS kb_prompt_assignment (
 id bigint NOT NULL, kb_id bigint DEFAULT NULL, purpose varchar(32) NOT NULL, prompt_version_id bigint NOT NULL, rollout_state varchar(32) NOT NULL DEFAULT 'active', prior_version_id bigint DEFAULT NULL, version_lock int NOT NULL DEFAULT 0, activated_by bigint DEFAULT NULL, activated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(id), UNIQUE KEY uk_prompt_assignment(kb_id,purpose)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='KB Prompt 生效版本';
