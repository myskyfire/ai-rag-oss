-- ============================================================
-- V1.19.0: 操作审计日志表 kb_audit_log
-- 设计依据：RAG平台功能实现状态详细清单 §可观测性/审计
-- 说明：记录管理面/写操作（创建、更新、删除、授权变更等）的审计轨迹，
--       与 log_query（检索/问答日志）语义分离。仅记录 ID/计数/路径等
--       低敏字段，绝不落 query 正文、answer 正文、chunk 正文、凭据、
--       Authorization 头或完整异常栈。
-- ============================================================

CREATE TABLE IF NOT EXISTS `kb_audit_log` (
  `id` bigint NOT NULL COMMENT '主键（雪花ID）',
  `trace_id` varchar(64) DEFAULT NULL COMMENT '链路追踪ID',
  `actor_user_id` bigint DEFAULT NULL COMMENT '操作者用户ID（未认证时为空）',
  `actor_role` varchar(32) DEFAULT NULL COMMENT '操作者角色：admin/user',
  `team_id` bigint DEFAULT NULL COMMENT '操作者所属团队ID（admin 为空）',
  `action` varchar(64) NOT NULL COMMENT '归一化动作：kb.create/kb.update/chunk.edit 等',
  `resource_type` varchar(32) NOT NULL COMMENT '资源类型：kb/item/chunk/api_key/member/model/datasource/upstream/feedback/eval/faq',
  `resource_id` varchar(128) DEFAULT NULL COMMENT '资源ID（路径中的主键段）',
  `target_kb_id` bigint DEFAULT NULL COMMENT '关联知识库ID（可推导时冗余，便于按 KB 过滤）',
  `method` varchar(8) NOT NULL COMMENT 'HTTP 方法',
  `path` varchar(256) NOT NULL COMMENT '请求路径（不含 query 参数）',
  `status_code` int DEFAULT NULL COMMENT 'HTTP 状态码',
  `success` tinyint NOT NULL DEFAULT 1 COMMENT '是否成功（status < 400）',
  `ip` varchar(64) DEFAULT NULL COMMENT '来源 IP（取自 X-Forwarded-For 首段/X-Real-IP/RemoteAddr）',
  `latency_ms` int DEFAULT NULL COMMENT '耗时（毫秒）',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
  PRIMARY KEY (`id`),
  KEY `idx_audit_log_created_at` (`created_at`),
  KEY `idx_audit_log_action` (`action`),
  KEY `idx_audit_log_resource` (`resource_type`, `resource_id`),
  KEY `idx_audit_log_actor` (`actor_user_id`),
  KEY `idx_audit_log_kb` (`target_kb_id`),
  KEY `idx_audit_log_trace` (`trace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='操作审计日志表';
