-- ============================================================
-- V1.43.0: 评测用例支持语义锚点（gold-portable / eval-kit）
-- 设计依据：ai-rag-doc/RAG评测体系激活改造方案.md §4.2
--
-- 目的：让 UI 评测体系能直接消费 eval-kit 的 124 条 portable gold，
--       语义锚点与 chunkNo/itemId/切分方式无关，文档重切后仍有效。
--
-- 幂等说明：与 V1.18.0 同写法——用 information_schema 判断列是否存在，
--       不用 CREATE PROCEDURE（docker-entrypoint-initdb.d 按分号切分会截断过程体）。
-- ============================================================

-- ---------- 1. kb_eval_case 增加语义锚点字段 ----------
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_eval_case'
      AND COLUMN_NAME = 'eval_mode'
);
SET @ddl = IF(@col_exists = 0,
    CONCAT(
        'ALTER TABLE kb_eval_case ',
        "ADD COLUMN eval_mode VARCHAR(16) NOT NULL DEFAULT 'id' COMMENT '评测模式：id=物理ID比对，anchor=语义锚点匹配' AFTER expected_chunk_ids, ",
        "ADD COLUMN anchor_json JSON NULL COMMENT '语义锚点定义 JSON：{expected:[anchor_id],forbidden:[anchor_id],scope:[逻辑文档键]}' AFTER eval_mode, ",
        "ADD COLUMN case_key VARCHAR(128) NULL COMMENT '来源用例稳定键（gold case id，如 simple-001）' AFTER anchor_json"
    ),
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 索引：case_key 便于追溯/去重
SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_eval_case'
      AND INDEX_NAME = 'idx_eval_case_case_key'
);
SET @ddl = IF(@idx_exists = 0,
    'ALTER TABLE kb_eval_case ADD KEY idx_eval_case_case_key (case_key)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ---------- 2. kb_eval_dataset 增加 gold 来源标识 ----------
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_eval_dataset'
      AND COLUMN_NAME = 'gold_source'
);
SET @ddl = IF(@col_exists = 0,
    CONCAT(
        'ALTER TABLE kb_eval_dataset ',
        "ADD COLUMN gold_source VARCHAR(128) NULL COMMENT '官方基准集来源文件名（如 gold-portable.json），source_type=gold 时有值' AFTER source_type, ",
        "ADD COLUMN eval_mode VARCHAR(16) NOT NULL DEFAULT 'id' COMMENT '评测模式：id=物理ID，anchor=语义锚点（gold 数据集为 anchor）' AFTER gold_source, ",
        "ADD COLUMN gold_config_json JSON NULL COMMENT 'gold 全局数据（anchors/documents/matching），评测时随 payload 传给 Python' AFTER eval_mode"
    ),
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
