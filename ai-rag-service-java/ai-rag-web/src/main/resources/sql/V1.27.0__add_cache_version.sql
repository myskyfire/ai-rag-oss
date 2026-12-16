-- V1.27.0__add_cache_version.sql
-- 检索结果缓存（能力 1）：版本表，用于缓存键的精确失效。
--
-- 设计要点：
--   1. 缓存键形如
--        rag:search:v1:{kbScopeHash}:{queryHash}:{paramsHash}:{aclVersion}:{contentVersion}
--      权限变更递增 acl_version、内容变更递增 content_version，旧键自然失效，
--      **不做 SCAN+DEL**。扫描删除有竞态窗口，且大键空间 SCAN 会阻塞 Redis。
--   2. 为什么把 acl 与 content 拆成两个维度而不是合成一个：
--         - 语义不同：权限变了 ≠ 文档内容变了，排查时要能区分是哪类变更导致的失效；
--         - 递增时机不同：权限变更由成员增删/角色调整触发，内容变更由索引版本切换触发；
--         - 合成一个会让"改权限"连带失效"内容没变的缓存"，命中率无谓掉一截。
--   3. scope 用定长字符串而非数字，便于后续扩展（如 faq/prompt 维度）而不改表结构。
--   4. 不预设行：缺少记录时读取默认返回 0。否则每次检索都要先写库，把读链路变成读写链路。

CREATE TABLE IF NOT EXISTS kb_cache_version (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    scope VARCHAR(32) NOT NULL COMMENT '版本维度：acl=权限 / content=内容',
    user_id BIGINT NOT NULL DEFAULT 0 COMMENT '用户ID；scope=content 时为 0（内容与具体用户无关）',
    kb_id BIGINT NOT NULL DEFAULT 0 COMMENT '知识库ID；0 表示全局维度',
    version BIGINT NOT NULL DEFAULT 0 COMMENT '版本号，单调递增',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_cache_version_scope_user_kb (scope, user_id, kb_id),
    KEY idx_cache_version_updated (updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='检索缓存失效版本表';
