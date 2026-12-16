-- V1.24.0__add_llm_usage_to_log_query.sql
-- LLM 成本治理（§二期）：问答链路捕获真实 token usage 并按模型单价估算成本。
-- usage 来源：Spring AI ChatResponse.metadata.usage（OpenAI 兼容接口返回的 prompt/completion tokens）。
--
-- 幂等说明：列与索引均先做存在性判断，可安全重复执行。
--       写法说明：不用 CREATE PROCEDURE / BEGIN...END。本目录脚本由 docker-compose
--       挂载到 /docker-entrypoint-initdb.d，以 `mysql < file.sql` 执行，客户端
--       按分号切分语句会截断过程体。改用 SET @ddl = IF(...) + PREPARE。

-- 5 列一次性补齐（以 llm_model 作为存在性哨兵）
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'log_query'
      AND COLUMN_NAME = 'llm_model'
);
SET @ddl = IF(@col_exists = 0,
    CONCAT(
        'ALTER TABLE log_query ',
        "ADD COLUMN llm_model VARCHAR(64) DEFAULT NULL COMMENT '本次回答使用的LLM模型编码', ",
        "ADD COLUMN prompt_tokens INT DEFAULT NULL COMMENT '输入token消耗', ",
        "ADD COLUMN completion_tokens INT DEFAULT NULL COMMENT '输出token消耗', ",
        "ADD COLUMN total_tokens INT DEFAULT NULL COMMENT '总token消耗', ",
        "ADD COLUMN llm_cost DECIMAL(12,6) DEFAULT NULL COMMENT '成本估算(元, 按rag.cost单价配置)'"
    ),
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- idx_log_query_llm_model
SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'log_query'
      AND INDEX_NAME = 'idx_log_query_llm_model'
);
SET @ddl = IF(@idx_exists = 0,
    'CREATE INDEX idx_log_query_llm_model ON log_query (llm_model)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- idx_log_query_created_llm
SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'log_query'
      AND INDEX_NAME = 'idx_log_query_created_llm'
);
SET @ddl = IF(@idx_exists = 0,
    'CREATE INDEX idx_log_query_created_llm ON log_query (created_at, query_type)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
