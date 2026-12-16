-- ============================================================
-- chat_user_memory 表：用户长期记忆（跨会话事实）
--
-- 设计说明：
-- 1. 一条记录 = 一条可独立检索/删除的原子事实，避免大段原文回放；
-- 2. user_id 做作用域隔离，会话删除不影响长期记忆；
-- 3. is_active=0 为软删除，保留审计轨迹；
-- 4. 向量直接存 MySQL embedding_json（不新建 Qdrant collection），复用 rag.embedding 现有配置；
--    未配置 embedding 时自动降级为字符 bigram 重合度 + 新鲜度召回。
-- ============================================================

CREATE TABLE IF NOT EXISTS chat_user_memory (
    id                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    memory_id         VARCHAR(64)  NOT NULL COMMENT '记忆业务 ID (UUID)',
    user_id           VARCHAR(64)  NOT NULL COMMENT '用户 ID（作用域隔离）',
    content           VARCHAR(1000) NOT NULL COMMENT '原子事实文本',
    embedding_json    MEDIUMTEXT            COMMENT '事实文本的 embedding 向量（JSON 数组，复用 rag.embedding 配置）',
    category          VARCHAR(32)  NOT NULL DEFAULT 'fact' COMMENT 'preference | fact | decision | plan',
    source_session_id VARCHAR(64)           COMMENT '首次产生该记忆的会话 ID',
    is_active         TINYINT      NOT NULL DEFAULT 1 COMMENT '1=有效 0=已删除',
    created_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_chat_user_memory_id (memory_id),
    KEY idx_chat_user_memory_user (user_id, is_active, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户长期记忆表';
