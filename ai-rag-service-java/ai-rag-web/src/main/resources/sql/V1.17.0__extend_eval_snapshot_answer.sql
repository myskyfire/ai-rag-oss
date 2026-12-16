-- ============================================================
-- V1.17.0: 评测支持答案质量模式 + 冻结快照 + 基线/门禁表
-- 设计依据：RAG能力矩阵与分期落地清单（答案质量评测）
--
-- 幂等说明：两段 ALTER 的列均先做存在性判断；建表已带 IF NOT EXISTS。
--       可安全重复执行。
--       写法说明：不用 CREATE PROCEDURE / BEGIN...END。本目录脚本由 docker-compose
--       挂载到 /docker-entrypoint-initdb.d，以 `mysql < file.sql` 执行，客户端
--       按分号切分语句会截断过程体。改用 SET @ddl = IF(...) + PREPARE。
-- ============================================================

-- kb_eval_task：4 列（以 eval_mode 作为存在性哨兵）
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_eval_task'
      AND COLUMN_NAME = 'eval_mode'
);
SET @ddl = IF(@col_exists = 0,
    CONCAT(
        'ALTER TABLE kb_eval_task ',
        "ADD COLUMN eval_mode VARCHAR(32) NOT NULL DEFAULT 'retrieval_only' COMMENT 'retrieval_only / answer_quality', ",
        "ADD COLUMN snapshot_json JSON NULL COMMENT '任务创建时冻结的 dataset/case/config/model/rubric 快照', ",
        "ADD COLUMN rubric_version VARCHAR(64) NULL COMMENT 'judge rubric 版本', ",
        "ADD COLUMN provenance_checksum VARCHAR(64) NULL COMMENT '快照内容哈希'"
    ),
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- kb_eval_result：6 列（以 answer_text 作为存在性哨兵）
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_eval_result'
      AND COLUMN_NAME = 'answer_text'
);
SET @ddl = IF(@col_exists = 0,
    CONCAT(
        'ALTER TABLE kb_eval_result ',
        "ADD COLUMN answer_text TEXT NULL COMMENT '答案评测生成的回答', ",
        "ADD COLUMN citations JSON NULL COMMENT '答案引用（retrieved docId/chunkId 列表）', ",
        "ADD COLUMN token_count INT NULL COMMENT '答案生成 token 消耗', ",
        "ADD COLUMN cost DOUBLE NULL COMMENT '答案生成成本', ",
        "ADD COLUMN failure_type VARCHAR(64) NULL COMMENT '失败分类（timeout/schema_invalid/model_unavailable）', ",
        "ADD COLUMN answer_metrics_json JSON NULL COMMENT 'faithfulness/correctness/relevance/completeness 等'"
    ),
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS kb_eval_baseline (
    id BIGINT NOT NULL,
    kb_id BIGINT NOT NULL,
    dataset_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL COMMENT '被 promote 的不可变评测任务',
    config_scope VARCHAR(128) NULL COMMENT '按检索配置分组的 scope',
    promoted_by BIGINT NOT NULL,
    promoted_at DATETIME NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_eval_baseline_scope (kb_id, dataset_id, config_scope),
    KEY idx_eval_baseline_kb (kb_id)
) COMMENT='授权用户显式 promote 的不可变评测基线';

CREATE TABLE IF NOT EXISTS kb_eval_gate (
    id BIGINT NOT NULL,
    kb_id BIGINT NOT NULL,
    policy_json JSON NOT NULL COMMENT '绝对阈值/相对退化/最小样本/错误与延迟约束',
    report_only TINYINT(1) NOT NULL DEFAULT 1 COMMENT '先 report-only，达到基线后再灰度 blocking',
    created_by BIGINT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_eval_gate_kb (kb_id)
) COMMENT='评测质量门禁策略（默认仅报告，不阻断）';
