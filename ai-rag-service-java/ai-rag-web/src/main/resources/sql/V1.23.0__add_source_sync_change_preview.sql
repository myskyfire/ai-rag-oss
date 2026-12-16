-- V1.23.0: 数据源同步变更预览与删除审批（preview 不产生删除）
CREATE TABLE IF NOT EXISTS kb_source_sync_change_set (
 id bigint NOT NULL, data_source_id bigint NOT NULL, kb_id bigint NOT NULL, checksum varchar(128) NOT NULL,
 inventory_complete tinyint NOT NULL DEFAULT 0, status varchar(32) NOT NULL DEFAULT 'ready_for_review', expires_at datetime NOT NULL,
 deletion_candidate_count int NOT NULL DEFAULT 0, approved_by bigint DEFAULT NULL, approved_at datetime DEFAULT NULL, idempotency_key varchar(128) DEFAULT NULL,
 created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(id), UNIQUE KEY uk_change_set_idempotency(data_source_id,idempotency_key), KEY idx_change_set_source_status(data_source_id,status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='数据源同步变更预览';
CREATE TABLE IF NOT EXISTS kb_source_sync_change (
 id bigint NOT NULL, change_set_id bigint NOT NULL, item_id bigint NOT NULL, source_ref varchar(512) DEFAULT NULL,
 change_type varchar(32) NOT NULL DEFAULT 'delete_candidate', reason varchar(128) DEFAULT NULL, status varchar(32) NOT NULL DEFAULT 'pending',
 PRIMARY KEY(id), UNIQUE KEY uk_change_set_item(change_set_id,item_id), KEY idx_sync_change_set(change_set_id,status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='同步变更候选明细';
