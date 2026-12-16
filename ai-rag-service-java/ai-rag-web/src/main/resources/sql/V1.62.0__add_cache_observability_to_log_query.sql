-- ============================================================
-- V1.62.0: 缓存可观测字段（G4，对标 WeKnora cache_status/call_purpose/前缀指纹）
-- 设计依据：可观测与审计增强方案（对标WeKnora差距补齐）.md §5 E4
-- 说明：
--   1) cache_status 五态 hit/miss/unreported/unsupported，保留旧 cache_hit 布尔列兼容；
--   2) call_purpose 标识本次 LLM 调用用途（answer/rewrite/summary），不落正文；
--   3) prompt_prefix_fp 为提示词前缀的短指纹（SHA-256 前 16 位），用于解释缓存键变化，
--      不落提示词正文（低敏约束）。
--   4) 幂等：以 cache_status 作为哨兵列，避免重复执行报错。
-- ============================================================

SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'log_query'
      AND COLUMN_NAME = 'cache_status'
);
SET @ddl = IF(@col_exists = 0,
    CONCAT(
        'ALTER TABLE log_query ',
        "ADD COLUMN cache_status VARCHAR(16) DEFAULT NULL COMMENT '缓存状态五态 hit/miss/unreported/unsupported（旧 cache_hit 布尔列保留兼容）' AFTER cache_hit, ",
        "ADD COLUMN call_purpose VARCHAR(24) DEFAULT NULL COMMENT 'LLM调用用途 answer/rewrite/summary', ",
        "ADD COLUMN prompt_prefix_fp VARCHAR(16) DEFAULT NULL COMMENT '提示词前缀短指纹(SHA-256前16位)，不落正文'"
    ),
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- idx_log_query_cache_status：便于按缓存状态聚合
SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'log_query'
      AND INDEX_NAME = 'idx_log_query_cache_status'
);
SET @ddl = IF(@idx_exists = 0,
    'CREATE INDEX idx_log_query_cache_status ON log_query (cache_status, created_at)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
