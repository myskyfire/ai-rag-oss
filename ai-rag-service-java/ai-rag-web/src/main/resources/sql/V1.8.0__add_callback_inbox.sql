-- V1.8.0__add_callback_inbox.sql
-- 内部任务/评测回调的持久化幂等收件箱。
-- 幂等边界为调用方系统、回调类型和 callback_id；请求摘要或任务编码不一致必须返回 409。
CREATE TABLE IF NOT EXISTS kb_callback_inbox (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    caller_sys_id VARCHAR(128) NOT NULL COMMENT '经服务端签名校验的调用方系统标识',
    callback_id VARCHAR(128) NOT NULL COMMENT '发送端为一次逻辑回调生成的稳定唯一ID',
    callback_type VARCHAR(16) NOT NULL COMMENT 'task|eval',
    task_code VARCHAR(128) NOT NULL COMMENT '关联任务编码',
    payload_digest CHAR(64) NOT NULL COMMENT '规范化请求体的SHA-256摘要',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '首次接收时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_kb_callback_inbox_caller_type_id (caller_sys_id, callback_type, callback_id),
    KEY idx_kb_callback_inbox_task_code (task_code),
    KEY idx_kb_callback_inbox_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='内部回调持久化幂等收件箱';
