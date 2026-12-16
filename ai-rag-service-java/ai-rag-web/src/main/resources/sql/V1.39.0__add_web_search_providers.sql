-- ═══════════════════════════════════════════════════════════════════════════
-- V1.39.0 联网搜索 Provider 配置表
--
-- 参考 WeKnora 的"接口 + 工厂注册表 + Provider 实体"设计，
-- 让 Chatbot 的联网搜索做成配置驱动：用户可新增多个搜索引擎实例
-- （tavily / searxng / bing / google / duckduckgo / zhipu），设默认、测连通。
--
-- 安全约束：
--   - api_key 以 ApiKeyResolver 的 ENC: 密文落库，查询接口不返回明文；
--   - base_url 仅 searxng 使用，服务端做 http/https 校验（防 SSRF 同网段探测需另行白名单）。
-- ═══════════════════════════════════════════════════════════════════════════

CREATE TABLE IF NOT EXISTS web_search_provider (
    id              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    provider_id     VARCHAR(64)  NOT NULL COMMENT '业务ID(UUID)',
    user_id         VARCHAR(64)  NOT NULL COMMENT '所属用户ID(作用域隔离)',
    name            VARCHAR(128) NOT NULL COMMENT '实例名称，如 My SearXNG',
    provider_type   VARCHAR(32)  NOT NULL COMMENT '引擎类型: tavily/searxng/bing/google/duckduckgo/zhipu',
    api_key_cipher  VARCHAR(1024) NULL COMMENT 'API Key 密文(ENC:前缀)，duckduckgo/searxng 可为空',
    base_url        VARCHAR(512)  NULL COMMENT '自托管地址，仅 searxng 使用',
    engine_id       VARCHAR(128)  NULL COMMENT 'Google Custom Search Engine ID，仅 google 使用',
    max_results     INT          NOT NULL DEFAULT 5 COMMENT '该实例默认返回条数 1-10',
    is_default      TINYINT      NOT NULL DEFAULT 0 COMMENT '是否用户默认实例 0/1',
    is_active       TINYINT      NOT NULL DEFAULT 1 COMMENT '是否启用 0/1',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_provider_id (provider_id),
    KEY idx_user_active (user_id, is_active),
    KEY idx_user_default (user_id, is_default)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='联网搜索 Provider 配置';
