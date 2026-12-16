-- V1.5.0 Chatbot 表字段补充
-- 在 V1.2.0 已有表结构基础上，使用 ALTER TABLE 补充缺失字段
--
-- 幂等说明：列与索引均先做存在性判断，可安全重复执行。
--       写法说明：不用 CREATE PROCEDURE / BEGIN...END。本目录脚本由 docker-compose
--       挂载到 /docker-entrypoint-initdb.d，以 `mysql < file.sql` 执行，客户端
--       按分号切分语句会截断过程体。改用 SET @ddl = IF(...) + PREPARE。

-- chat_session: 补充 kb_id 字段（ChatSessionEntity.kbId）
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'chat_session'
      AND COLUMN_NAME = 'kb_id'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE chat_session ADD COLUMN kb_id BIGINT COMMENT '知识库ID' AFTER user_id",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'chat_session'
      AND INDEX_NAME = 'idx_chat_session_kb_id'
);
SET @ddl = IF(@idx_exists = 0,
    'CREATE INDEX idx_chat_session_kb_id ON chat_session (kb_id)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- chat_message: 补充 sources 字段（ChatMessageEntity.sources）
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'chat_message'
      AND COLUMN_NAME = 'sources'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE chat_message ADD COLUMN sources TEXT COMMENT 'JSON: 引用的知识来源' AFTER references_json",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
