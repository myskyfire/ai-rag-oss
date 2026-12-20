-- ============================================================
-- V1.76.0: 团队存储额度（替代 V1.75.0 的多维度配额策略）
--
-- 定位：中台提供存储，但不为业务方的存储无限买单。
--   · 每个团队默认 10GB 额度，由中台承担；
--   · 超额部分需团队自行承担费用，故超额时硬拦截上传；
--   · 平台管理员可为单个团队调整额度（付费扩容入口）。
--
-- 只保留一个维度：存储容量。知识库数/文档数/日上传次数等无实际
-- 资源约束意义的维度全部移除。
--
-- 约定：表中无记录的团队使用默认额度（rag.quota.default-storage-bytes，默认 10GB）。
-- ============================================================
CREATE TABLE IF NOT EXISTS `sys_team_storage_quota` (
    `team_id`      bigint      NOT NULL COMMENT '团队ID',
    `quota_bytes`  bigint      NOT NULL DEFAULT 10737418240 COMMENT '存储额度字节，默认 10GB',
    `updated_at`   datetime    DEFAULT NULL,
    `updated_by`   bigint      DEFAULT NULL COMMENT '最后修改人（平台管理员）',
    PRIMARY KEY (`team_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='团队存储额度（中台承担默认额度，超额需团队承担）';
