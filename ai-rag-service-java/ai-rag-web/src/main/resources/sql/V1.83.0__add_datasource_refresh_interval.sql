-- ============================================================
-- V1.83.0: 外部数据源定时轮询策略
--
-- 背景：多源接入已有手动触发（triggerSync）与外部 API 推送（api_push），
--   但缺少平台侧定时拉取能力。sync_mode 字段原本已注释 manual/schedule，
--   本迁移补齐 schedule 模式所需的刷新间隔配置。
--
-- 变更：
--   kb_data_source 增 refresh_interval_sec 列（秒）；NULL 或 0 表示仅手动。
--   调度器按 refresh_interval_sec 到期扫描，Redis SET NX 做多实例去重。
--
-- 幂等：按 information_schema 判定，重复执行安全。
-- ============================================================

SET @has_col = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_data_source'
      AND COLUMN_NAME = 'refresh_interval_sec'
);
SET @ddl = IF(@has_col = 0,
    "ALTER TABLE `kb_data_source` ADD COLUMN `refresh_interval_sec` int DEFAULT NULL COMMENT '定时同步间隔（秒），NULL表示仅手动；有效范围60~2592000' AFTER `sync_mode`",
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
