-- Repair deployments where kb_data_source.config_json was created without a default.
-- JSON defaults require MySQL 8.0.13+; the application still writes {} defensively.
UPDATE kb_data_source
SET config_json = JSON_OBJECT()
WHERE config_json IS NULL;

ALTER TABLE kb_data_source
    MODIFY COLUMN config_json JSON NOT NULL DEFAULT (JSON_OBJECT()) COMMENT '数据源连接配置；飞书凭据以 AES-GCM 密文保存';
