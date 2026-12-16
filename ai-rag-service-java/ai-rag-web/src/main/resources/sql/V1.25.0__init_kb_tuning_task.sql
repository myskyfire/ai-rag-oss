-- V1.25.0__init_kb_tuning_task.sql
-- 自动化参数微调实验平台（评测设计文档 §10 三期）：基于评测数据集做检索参数自动搜索。

CREATE TABLE IF NOT EXISTS kb_tuning_task (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    task_code VARCHAR(64) NOT NULL COMMENT '任务编码 TUNE-xxx',
    dataset_id BIGINT NOT NULL COMMENT '评测数据集ID（搜索用例来源）',
    kb_id BIGINT DEFAULT NULL COMMENT '目标知识库',
    search_space JSON NOT NULL COMMENT '参数搜索空间 {"top_k":{"type":"int","low":5,"high":30},"search_mode":{"type":"categorical","choices":["hybrid","vector"]}}',
    n_trials INT NOT NULL DEFAULT 10 COMMENT '搜索试验次数',
    task_status VARCHAR(32) NOT NULL DEFAULT 'running' COMMENT 'running/completed/failed',
    best_params JSON DEFAULT NULL COMMENT '最优参数组合',
    best_score DOUBLE DEFAULT NULL COMMENT '最优目标分（加权: 效果+延迟惩罚）',
    trial_results JSON DEFAULT NULL COMMENT '全部试验结果 [{params, score, metrics, latencyMs}]',
    completed_trials INT NOT NULL DEFAULT 0 COMMENT '已完成试验数',
    error_message VARCHAR(1024) DEFAULT NULL COMMENT '失败原因',
    created_by BIGINT DEFAULT NULL COMMENT '创建人',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    finished_at DATETIME DEFAULT NULL COMMENT '完成时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_tuning_task_code (task_code),
    KEY idx_tuning_dataset (dataset_id),
    KEY idx_tuning_status (task_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='参数微调实验任务表';
