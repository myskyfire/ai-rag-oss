-- V1.0.0.1__init_kb_task.sql
-- kb_task 表完整 DDL，与 Python MySQLClient.CREATE_TASK_TABLE_SQL 对齐。
-- 适用环境: MySQL 8.0+, 字符集 utf8mb4

CREATE TABLE IF NOT EXISTS kb_task (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    task_code VARCHAR(128) NOT NULL COMMENT '任务唯一编码',
    task_type VARCHAR(32) NOT NULL COMMENT '任务类型: sync|parse|clean|chunk|embed|index|reindex|delete_index|cleanup',
    item_id BIGINT DEFAULT NULL COMMENT '关联知识对象ID',
    file_id BIGINT DEFAULT NULL COMMENT '关联文件ID',
    source_type VARCHAR(32) DEFAULT NULL COMMENT '来源类型: upload|datasource|feishu',
    trigger_type VARCHAR(32) DEFAULT 'manual' COMMENT '触发方式: manual|schedule|api',
    task_status VARCHAR(32) NOT NULL DEFAULT 'pending' COMMENT '任务状态: pending|processing|success|failed|canceled',
    retry_count INT NOT NULL DEFAULT 0 COMMENT '当前重试次数',
    max_retry_count INT NOT NULL DEFAULT 3 COMMENT '最大重试次数',
    next_retry_time DATETIME DEFAULT NULL COMMENT '下次重试时间',
    error_code VARCHAR(64) DEFAULT NULL COMMENT '错误码',
    error_message TEXT DEFAULT NULL COMMENT '错误详情',
    payload JSON DEFAULT NULL COMMENT '任务荷载（configSnapshot/fileInfo等）',
    worker_id VARCHAR(64) DEFAULT NULL COMMENT '执行该任务的Worker标识',
    heartbeat_at DATETIME DEFAULT NULL COMMENT '最后一次心跳时间',
    dispatch_version INT NOT NULL DEFAULT 0 COMMENT '分发版本号（乐观锁）',
    started_at DATETIME DEFAULT NULL COMMENT '任务开始执行时间',
    finished_at DATETIME DEFAULT NULL COMMENT '任务完成时间',
    created_by BIGINT DEFAULT NULL COMMENT '创建人ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_kb_task_task_code (task_code),
    KEY idx_kb_task_task_type (task_type),
    KEY idx_kb_task_task_status (task_status),
    KEY idx_kb_task_item_id (item_id),
    KEY idx_kb_task_source_type (source_type),
    KEY idx_kb_task_created_at (created_at),
    KEY idx_kb_task_heartbeat_at (heartbeat_at),
    KEY idx_kb_task_next_retry_time (next_retry_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识库异步任务表';
