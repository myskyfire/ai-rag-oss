-- =====================================================
-- 评测体系基础表（MySQL 8.0+）
--
-- 说明：
--   本脚本是「从零建库」的基线，只包含评测体系最初版本的 5 张表。
--   后续迁移会在此基础上追加字段/表，按版本号顺序执行：
--     V1.17.0__extend_eval_snapshot_answer.sql  -> 追加 eval_mode/snapshot_json 等，
--                                                  并创建 kb_eval_baseline / kb_eval_gate
--     V1.18.0__add_eval_gate_status.sql          -> 追加 gate_status / gate_report_json
--     V1.21.0__add_eval_candidate.sql            -> 创建 kb_eval_candidate
--
--   因此这里的列定义刻意保持「初始态」，不要提前吸收后续迁移的列，
--   否则那些迁移会因 Duplicate column 失败。
--
-- 建表顺序（被引用方在前）：
--   kb_eval_dataset -> kb_eval_case -> kb_eval_case_label
--   kb_eval_task / kb_eval_result（逻辑引用 case 与 dataset）
--
-- 外键：不创建。与项目其余基线脚本保持一致，由应用层保证引用完整性。
-- =====================================================

-- -------------------------------------------------------
-- 1. 评测数据集表 —— 管理评测数据集（手工创建或从日志导入）
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_eval_dataset` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `dataset_name` varchar(128) NOT NULL COMMENT '数据集名称',
  `description` text DEFAULT NULL COMMENT '数据集描述',
  `kb_id` bigint DEFAULT NULL COMMENT '关联知识库ID（为空表示跨知识库通用）',
  `source_type` varchar(32) NOT NULL DEFAULT 'manual' COMMENT '来源类型：manual=手工创建，log_import=从查询日志导入',
  `case_count` int NOT NULL DEFAULT 0 COMMENT '用例数量（冗余计数）',
  `import_query` text DEFAULT NULL COMMENT '导入时的筛选条件（JSON，记录log_import的来源查询）',
  `created_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_eval_dataset_kb_id` (`kb_id`),
  KEY `idx_eval_dataset_source_type` (`source_type`),
  KEY `idx_eval_dataset_created_at` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='评测数据集表';

-- -------------------------------------------------------
-- 2. 评测用例表 —— 单个评测用例（问题 + 期望答案/文档）
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_eval_case` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `dataset_id` bigint NOT NULL COMMENT '所属数据集ID',
  `question` text NOT NULL COMMENT '评测问题',
  `expected_answer` text DEFAULT NULL COMMENT '期望答案（文本）',
  `expected_doc_ids` json DEFAULT NULL COMMENT '期望命中的文档ID列表（JSON数组）',
  `expected_chunk_ids` json DEFAULT NULL COMMENT '期望命中的分片ID列表（JSON数组）',
  `source_query_log_id` bigint DEFAULT NULL COMMENT '来源查询日志ID（从log_import导入时记录）',
  `difficulty` varchar(32) DEFAULT 'medium' COMMENT '难度：easy/medium/hard',
  `sort_order` int NOT NULL DEFAULT 0 COMMENT '排序序号',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_eval_case_dataset_id` (`dataset_id`),
  KEY `idx_eval_case_difficulty` (`difficulty`),
  KEY `idx_eval_case_source_query_log_id` (`source_query_log_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='评测用例表';

-- -------------------------------------------------------
-- 3. 评测用例标签表 —— 用例的多标签分类
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_eval_case_label` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `case_id` bigint NOT NULL COMMENT '关联用例ID',
  `label_name` varchar(64) NOT NULL COMMENT '标签名称',
  `label_value` varchar(128) DEFAULT NULL COMMENT '标签值',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_eval_case_label_case_id` (`case_id`),
  KEY `idx_eval_case_label_name` (`label_name`),
  UNIQUE KEY `uk_eval_case_label_case_label` (`case_id`, `label_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='评测用例标签表';

-- -------------------------------------------------------
-- 4. 评测任务表 —— 一次评测执行任务
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_eval_task` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `task_code` varchar(128) NOT NULL COMMENT '任务编码，唯一',
  `dataset_id` bigint NOT NULL COMMENT '关联数据集ID',
  `kb_id` bigint DEFAULT NULL COMMENT '评测目标知识库ID（为空则使用用例关联的知识库）',
  `task_status` varchar(32) NOT NULL DEFAULT 'pending' COMMENT '任务状态：pending/running/completed/failed/cancelled',
  `eval_config` json DEFAULT NULL COMMENT '评测配置（检索参数覆盖、embedding模型、topK等）',
  `total_cases` int NOT NULL DEFAULT 0 COMMENT '总用例数',
  `completed_cases` int NOT NULL DEFAULT 0 COMMENT '已完成用例数',
  `metric_summary` json DEFAULT NULL COMMENT '汇总指标（recall@k, MRR, nDCG等）',
  `error_message` text DEFAULT NULL COMMENT '错误信息',
  `started_at` datetime DEFAULT NULL COMMENT '开始时间',
  `finished_at` datetime DEFAULT NULL COMMENT '完成时间',
  `created_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_eval_task_task_code` (`task_code`),
  KEY `idx_eval_task_dataset_id` (`dataset_id`),
  KEY `idx_eval_task_kb_id` (`kb_id`),
  KEY `idx_eval_task_status` (`task_status`),
  KEY `idx_eval_task_created_at` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='评测任务表';

-- -------------------------------------------------------
-- 5. 评测结果表 —— 单条用例的评测结果
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_eval_result` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `task_id` bigint NOT NULL COMMENT '关联评测任务ID',
  `case_id` bigint NOT NULL COMMENT '关联用例ID',
  `rank` int DEFAULT NULL COMMENT '期望文档在召回结果中的排名（0表示未召回）',
  `score` decimal(10,6) DEFAULT NULL COMMENT '召回分数',
  `recall_at_k` json DEFAULT NULL COMMENT 'recall@k 结果（JSON：{"5":1,"10":1}）',
  `mrr` decimal(10,6) DEFAULT NULL COMMENT 'MRR值',
  `ndcg_at_k` json DEFAULT NULL COMMENT 'nDCG@k 结果（JSON）',
  `recalled_doc_ids` json DEFAULT NULL COMMENT '实际召回的文档ID列表（JSON）',
  `recalled_chunk_ids` json DEFAULT NULL COMMENT '实际召回的分片ID列表（JSON）',
  `latency_ms` int DEFAULT NULL COMMENT '检索耗时（毫秒）',
  `error_message` text DEFAULT NULL COMMENT '单条错误信息',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_eval_result_task_id` (`task_id`),
  KEY `idx_eval_result_case_id` (`case_id`),
  KEY `idx_eval_result_rank` (`rank`),
  UNIQUE KEY `uk_eval_result_task_case` (`task_id`, `case_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='评测结果表';
