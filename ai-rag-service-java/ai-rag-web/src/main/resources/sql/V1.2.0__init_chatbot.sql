-- ============================================================
-- chat_session 表：聊天会话表
-- 设计依据：RAG智能聊天机器人（Chatbot）设计方案.md §8
-- ============================================================

CREATE TABLE IF NOT EXISTS chat_session (
    id              BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    session_id      VARCHAR(64)  NOT NULL COMMENT '会话业务 ID (UUID)',
    user_id         VARCHAR(64)  NOT NULL COMMENT '用户 ID（关联用户体系）',
    title           VARCHAR(256)          COMMENT '会话标题（首轮消息摘要）',
    status          VARCHAR(16)  NOT NULL DEFAULT 'active' COMMENT 'active | archived',
    scope_kb_ids    JSON                  COMMENT '会话槽位: 限定的知识库ID列表',
    scope_topic     VARCHAR(256)          COMMENT '会话槽位: 用户关注的主题',
    scope_search_type VARCHAR(32)         COMMENT '会话槽位: kb_qa | help',
    message_count   INT          NOT NULL DEFAULT 0 COMMENT '消息计数',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_chat_session_id (session_id),
    KEY idx_chat_session_user_id (user_id),
    KEY idx_chat_session_updated_at (updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='聊天会话表';

-- ============================================================
-- chat_message 表：聊天消息表
-- 设计依据：RAG智能聊天机器人（Chatbot）设计方案.md §8
-- ============================================================

CREATE TABLE IF NOT EXISTS chat_message (
    id              BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    message_id      VARCHAR(64)  NOT NULL COMMENT '消息业务 ID (UUID)',
    session_id      VARCHAR(64)  NOT NULL COMMENT '所属会话 ID',
    role            VARCHAR(16)  NOT NULL COMMENT 'user | assistant | tool | system',
    content         MEDIUMTEXT   NOT NULL COMMENT '消息内容',
    tool_name       VARCHAR(64)           COMMENT '工具名称（role=tool 时）',
    tool_args       JSON                  COMMENT '工具调用参数',
    tool_result     MEDIUMTEXT            COMMENT '工具返回结果摘要',
    references_json JSON                  COMMENT '引用文档列表 [{title, sourceUrl, snippet}]',
    token_count     INT                   COMMENT 'token 消耗估算',
    seq             INT          NOT NULL COMMENT '会话内序号，从 1 递增',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_chat_message_id (message_id),
    KEY idx_chat_message_session_id (session_id),
    KEY idx_chat_message_session_seq (session_id, seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='聊天消息表';
