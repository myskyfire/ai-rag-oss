-- =====================================================
-- V1.57.0__add_source_sync_idempotency.sql
-- Q2：外部推送幂等键 + 单调同步序号（防重复提交 / 防旧数据覆盖新数据）
--
-- 设计：
--   * kb_source_sync_run.idempotency_key：批级幂等键，同 (source, key) 重复推送直接返回首次结果。
--   * kb_source_sync_seq：条目级单调序号，记录每个 (source, sourceRef) 已接受的最大 sync_seq，
--     新推送的 seq 必须 > 已接受最大序号；<= 视为乱序旧数据拒收。
-- 边界：与既有上传幂等（sourceRef/docKey）合并使用，不另起通用幂等框架。
--
-- 幂等：按 information_schema 判定，用 SET @ddl + PREPARE 条件执行，重复执行安全。
-- =====================================================

-- 1) 补幂等键列（已存在则跳过）
SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_source_sync_run'
      AND COLUMN_NAME = 'idempotency_key'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE `kb_source_sync_run` ADD COLUMN `idempotency_key` varchar(128) DEFAULT NULL COMMENT '外部推送批幂等键（与 source_id 联合唯一）' AFTER `trace_id`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2) 幂等键唯一索引（已存在则跳过）
SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_source_sync_run'
      AND INDEX_NAME = 'uk_source_sync_run_idem'
);
SET @ddl = IF(@has_idx = 0,
    "ALTER TABLE `kb_source_sync_run` ADD UNIQUE KEY `uk_source_sync_run_idem` (`data_source_id`, `idempotency_key`)",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3) 单调同步序号表
CREATE TABLE IF NOT EXISTS `kb_source_sync_seq` (
  `id` bigint NOT NULL COMMENT '主键（雪花ID）',
  `data_source_id` bigint NOT NULL COMMENT '数据源 ID',
  `source_ref` varchar(255) NOT NULL COMMENT '外部条目稳定标识（sourceRef/docKey）',
  `last_seq` bigint NOT NULL COMMENT '已接受的最大同步序号',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_source_sync_seq_ref` (`data_source_id`, `source_ref`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='外部推送单调同步序号（按条目）';
