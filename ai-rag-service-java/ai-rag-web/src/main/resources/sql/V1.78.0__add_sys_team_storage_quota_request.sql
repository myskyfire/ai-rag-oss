-- ============================================================
-- V1.78.0: 团队存储额度扩容申请单（轻量留痕，不是多级审批流）
--
-- 定位：额度扩充是低频 + 高上下文的成本决策，决策仍交给人（联系中台负责人），
--   系统只负责让这个过程可追溯：团队发起申请 → 平台管理员批准/驳回 → 结果留痕。
--   · 不做多级审批、不做自动扩容、不进现有审批工作台；
--   · 批准时直接改团队额度（复用付费扩容入口），即时生效；
--   · 提交通知平台管理员，结果通知申请人，复用现有站内信。
--
-- 状态：PENDING（待处理）/ APPROVED（已批准）/ REJECTED（已驳回）。
-- ============================================================
CREATE TABLE IF NOT EXISTS `sys_team_storage_quota_request` (
    `id`              bigint       NOT NULL AUTO_INCREMENT COMMENT '申请单ID',
    `team_id`         bigint       NOT NULL COMMENT '申请团队ID',
    `requested_bytes` bigint       NOT NULL COMMENT '申请的额度（字节）',
    `current_bytes`   bigint       DEFAULT NULL COMMENT '申请提交时的当前额度快照（字节）',
    `reason`          varchar(500) DEFAULT NULL COMMENT '申请原因（选填）',
    `status`          varchar(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/APPROVED/REJECTED',
    `applicant_id`    bigint       DEFAULT NULL COMMENT '申请人userId',
    `applicant_name`  varchar(100) DEFAULT NULL COMMENT '申请人显示名快照',
    `decided_by`      bigint       DEFAULT NULL COMMENT '审批人userId（平台管理员）',
    `decision_note`   varchar(500) DEFAULT NULL COMMENT '审批意见（驳回原因）',
    `created_at`      datetime     DEFAULT NULL COMMENT '提交时间',
    `decided_at`      datetime     DEFAULT NULL COMMENT '审批时间',
    PRIMARY KEY (`id`),
    KEY `idx_status` (`status`),
    KEY `idx_team` (`team_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='团队存储额度扩容申请单（轻量留痕，非多级审批）';
