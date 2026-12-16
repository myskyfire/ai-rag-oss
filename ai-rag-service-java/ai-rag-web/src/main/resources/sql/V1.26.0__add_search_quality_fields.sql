-- V1.26.0__add_search_quality_fields.sql
-- 检索质量指标（能力 4）：为 log_query 补齐"质量维度"所需字段。
-- 背景：现有 log_query 只记 result_count/latency_ms，无法回答
--       "检索是不是变差了"——缺 top_score、召回来源分布、缓存命中信息。
-- 存储策略：召回来源用 JSON（数量可变），其余用定长列便于聚合。
--
-- 幂等说明：列与索引均先做存在性判断，可安全重复执行。
--       写法说明：不用 CREATE PROCEDURE / BEGIN...END。本目录脚本由 docker-compose
--       挂载到 /docker-entrypoint-initdb.d，以 `mysql < file.sql` 执行，客户端
--       按分号切分语句会截断过程体。改用 SET @ddl = IF(...) + PREPARE。

-- 5 列一次性补齐（以 top_score 作为存在性哨兵）
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'log_query'
      AND COLUMN_NAME = 'top_score'
);
SET @ddl = IF(@col_exists = 0,
    CONCAT(
        'ALTER TABLE log_query ',
        "ADD COLUMN top_score DOUBLE DEFAULT NULL COMMENT '本次检索最高融合分，用于 low_score_rate 指标', ",
        "ADD COLUMN recall_sources JSON DEFAULT NULL COMMENT '各路召回命中数分布，如 {\"vector\":3,\"keyword\":1}', ",
        "ADD COLUMN search_mode VARCHAR(32) DEFAULT NULL COMMENT '本次检索模式 vector/keyword/title_tag/hybrid', ",
        "ADD COLUMN cache_hit TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否命中检索结果缓存，0=否 1=是', ",
        "ADD COLUMN zero_result TINYINT(1) NOT NULL DEFAULT 0 COMMENT '结果数为0标记，冗余存储以便走索引聚合'"
    ),
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- idx_log_query_created_mode
SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'log_query'
      AND INDEX_NAME = 'idx_log_query_created_mode'
);
SET @ddl = IF(@idx_exists = 0,
    'CREATE INDEX idx_log_query_created_mode ON log_query (created_at, search_mode)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- idx_log_query_zero_result
SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'log_query'
      AND INDEX_NAME = 'idx_log_query_zero_result'
);
SET @ddl = IF(@idx_exists = 0,
    'CREATE INDEX idx_log_query_zero_result ON log_query (zero_result, created_at)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
