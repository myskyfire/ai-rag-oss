-- ============================================================
-- V1.80.0: 扩展知识维护工单来源（查询懒触发 / 用户反馈）
--
-- 兼容已执行 V1.79.0 的库，按 information_schema 逐项幂等补齐：
--   · source：区分 query_lazy（查询懒触发）与 user_feedback（用户反馈）
--   · feedback_id：关联首次触发的 log_feedback.id（便于回溯）
--   · reported_by：反馈提交人（便于提问者查看自己提交的工单进展）
-- ============================================================
DELIMITER $$
DROP PROCEDURE IF EXISTS sp_v180_extend_maintenance_ticket $$
CREATE PROCEDURE sp_v180_extend_maintenance_ticket()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'kb_knowledge_maintenance_ticket'
          AND COLUMN_NAME = 'source'
    ) THEN
        ALTER TABLE `kb_knowledge_maintenance_ticket`
            ADD COLUMN `source` varchar(24) NOT NULL DEFAULT 'query_lazy'
            COMMENT '工单来源：query_lazy/user_feedback';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'kb_knowledge_maintenance_ticket'
          AND COLUMN_NAME = 'feedback_id'
    ) THEN
        ALTER TABLE `kb_knowledge_maintenance_ticket`
            ADD COLUMN `feedback_id` bigint DEFAULT NULL COMMENT '关联反馈ID（仅用户反馈来源）';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'kb_knowledge_maintenance_ticket'
          AND COLUMN_NAME = 'reported_by'
    ) THEN
        ALTER TABLE `kb_knowledge_maintenance_ticket`
            ADD COLUMN `reported_by` bigint DEFAULT NULL COMMENT '反馈提交人ID（仅用户反馈来源）';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'kb_knowledge_maintenance_ticket'
          AND INDEX_NAME = 'idx_maintenance_feedback'
    ) THEN
        ALTER TABLE `kb_knowledge_maintenance_ticket`
            ADD KEY `idx_maintenance_feedback` (`feedback_id`);
    END IF;
END $$
CALL sp_v180_extend_maintenance_ticket() $$
DROP PROCEDURE IF EXISTS sp_v180_extend_maintenance_ticket $$
DELIMITER ;
