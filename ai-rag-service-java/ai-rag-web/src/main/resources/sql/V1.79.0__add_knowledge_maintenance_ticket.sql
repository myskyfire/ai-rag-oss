-- ============================================================
-- V1.79.0: 知识维护工单（查询懒触发）
--
-- 定位：检索命中时发现知识新鲜度到期或内容冲突，才按需为负责人开单，
--   不做定时全量扫描（文档规模增长时扫描成本过高）。
--   · 幂等：同一 dedup_key 在工单未关闭前只允许存在一条；
--   · 旁路：工单创建与站内信投递失败不影响检索返回（fail-soft）；
--   · 通知正文仅含标题/原因/链接，不含受限文档正文。
-- ============================================================
CREATE TABLE IF NOT EXISTS `kb_knowledge_maintenance_ticket` (
    `id`              bigint       NOT NULL COMMENT '工单ID（应用侧雪花生成）',
    `dedup_key`       varchar(256) NOT NULL COMMENT '幂等键：issueType:itemId:relatedItemId',
    `issue_type`      varchar(32)  NOT NULL COMMENT 'knowledge_stale/knowledge_aging/knowledge_conflict',
    `kb_id`           bigint       DEFAULT NULL COMMENT '知识库ID',
    `item_id`         bigint       NOT NULL COMMENT '主知识对象ID',
    `related_item_id` bigint       DEFAULT NULL COMMENT '冲突对方知识对象ID（仅冲突工单）',
    `status`          varchar(16)  NOT NULL DEFAULT 'open' COMMENT 'open/closed',
    `reason`          varchar(512) DEFAULT NULL COMMENT '触发原因（低敏提示）',
    `created_at`      datetime     DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`      datetime     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_maintenance_dedup_key` (`dedup_key`),
    KEY `idx_maintenance_item_status` (`item_id`, `status`),
    KEY `idx_maintenance_kb_status` (`kb_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识维护工单（查询懒触发，幂等去重）';
