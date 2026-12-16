-- =====================================================
-- V1.58.0__add_acl_change_approval.sql
-- B6：授权变更审批台账（知识库共享/ACL 变更走审批，通过才生效）
--
-- 状态机：pending → approved / rejected；不引入工作流引擎，复用既有审批状态机模式。
-- 变更意图以 JSON 存储（action + 参数），审批通过后由应用层调用 ACL 规则接口真正生效。
-- =====================================================

CREATE TABLE IF NOT EXISTS `kb_acl_change_approval` (
  `id` bigint NOT NULL COMMENT '主键（雪花ID）',
  `kb_id` bigint NOT NULL COMMENT '目标知识库 ID',
  `action` varchar(32) NOT NULL COMMENT '变更动作：create/delete',
  `payload_json` text NOT NULL COMMENT '变更参数 JSON（create 的资源/主体/权限，或 delete 的 ruleId）',
  `status` varchar(32) NOT NULL DEFAULT 'pending' COMMENT '状态：pending/approved/rejected',
  `requested_by` bigint DEFAULT NULL COMMENT '申请人',
  `approved_by` bigint DEFAULT NULL COMMENT '审批人',
  `comment` varchar(500) DEFAULT NULL COMMENT '审批意见',
  `checksum` varchar(64) DEFAULT NULL COMMENT '变更意图哈希，防篡改',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `decided_at` datetime DEFAULT NULL COMMENT '审批时间',
  PRIMARY KEY (`id`),
  KEY `idx_acl_appr_kb` (`kb_id`),
  KEY `idx_acl_apcl_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='授权变更审批台账';
