-- V1.27.0.1__add_kb_acl_version.sql
-- 检索结果缓存（能力 1）：缓存失效版本表。
--
-- 说明：本脚本与同版本的 V1.27.0__add_cache_version.sql 目标表一致，
--       两者都是 CREATE TABLE IF NOT EXISTS，重复执行无害（幂等）。
--       保留本文件名是为了兼容已按此名登记过的变更记录。
--
-- 设计要点：
--   1. 缓存键形如
--        rag:search:v1:{kbScopeHash}:{queryHash}:{paramsHash}:{aclVersion}:{contentVersion}
--      权限变更递增 acl 维度、内容变更递增 content 维度，旧键自然失效，
--      **不做 SCAN+DEL**。扫描删除有竞态窗口，且大键空间 SCAN 会阻塞 Redis。
--   2. scope 区分两个维度：
--        acl     —— 权限维度，按 (user_id, kb_id) 计数；
--        content —— 内容维度，user_id 固定 0（内容与具体用户无关）。
--   3. 不预设行：缺少记录时读取默认返回 0，避免每次检索都要先写库。

CREATE TABLE IF NOT EXISTS kb_cache_version (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    scope VARCHAR(32) NOT NULL COMMENT '版本维度：acl=权限 / content=内容',
    user_id BIGINT NOT NULL DEFAULT 0 COMMENT '用户ID；scope=content 时为 0',
    kb_id BIGINT NOT NULL DEFAULT 0 COMMENT '知识库ID；0 表示全局维度',
    version BIGINT NOT NULL DEFAULT 0 COMMENT '版本号，单调递增',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_cache_version_scope_user_kb (scope, user_id, kb_id),
    KEY idx_cache_version_updated (updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='检索缓存失效版本表';
