-- 任务死信表（元数据体系与失败处理改造方案 §3，借鉴 WeKnora task_dead_letters）
-- 关键决策：
--   1. kb_task 任务重试耗尽（retry_count >= max_retry_count）且最终 failed 时，
--      落一条死信记录，供失败卡片下钻查看原因与手动重放；kb_task 本身保留不动。
--   2. task_code 唯一，写死信幂等（重复补偿/回调不会重复记录）。
--   3. 区分可重试/永久失败：failure_kind = permanent | exhausted，供运营判断重放价值。

CREATE TABLE IF NOT EXISTS kb_task_dead_letter (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    task_code VARCHAR(128) NOT NULL COMMENT '原任务编码（唯一，幂等键）',
    task_type VARCHAR(32) DEFAULT NULL COMMENT '任务类型',
    item_id BIGINT DEFAULT NULL COMMENT '关联知识对象ID',
    kb_id BIGINT DEFAULT NULL COMMENT '关联知识库ID（可从 payload 解析，无则 null）',
    failure_kind VARCHAR(16) NOT NULL DEFAULT 'exhausted' COMMENT '失败类型: permanent 永久失败 / exhausted 重试耗尽',
    error_code VARCHAR(64) DEFAULT NULL COMMENT '末次错误码',
    last_error TEXT DEFAULT NULL COMMENT '末次错误详情（已脱敏）',
    fail_count INT NOT NULL DEFAULT 0 COMMENT '累计失败次数',
    payload TEXT DEFAULT NULL COMMENT '原任务荷载快照（供手动重放）',
    replayed TINYINT NOT NULL DEFAULT 0 COMMENT '是否已重放: 0 否 / 1 是',
    replayed_at DATETIME DEFAULT NULL COMMENT '重放时间',
    failed_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '进入死信时间',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_task_dead_letter_task_code (task_code),
    KEY idx_task_dead_letter_kb_id (kb_id),
    KEY idx_task_dead_letter_failed_at (failed_at),
    KEY idx_task_dead_letter_replayed (replayed)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识库任务死信表';
