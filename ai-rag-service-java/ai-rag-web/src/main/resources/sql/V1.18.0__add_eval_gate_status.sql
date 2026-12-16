-- ============================================================
-- V1.18.0: kb_eval_task 增加质量门禁结果字段
-- 设计依据：评测质量门禁设计（默认仅报告，不阻断）
--
-- 幂等说明：所有列先做存在性判断，可安全重复执行。
--       写法说明：不用 CREATE PROCEDURE / BEGIN...END。本目录脚本由 docker-compose
--       挂载到 /docker-entrypoint-initdb.d，以 `mysql < file.sql` 执行，客户端
--       按分号切分语句会截断过程体。改用 SET @ddl = IF(...) + PREPARE。
-- ============================================================

-- 2 列一次性补齐（以 gate_status 作为存在性哨兵）
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_eval_task'
      AND COLUMN_NAME = 'gate_status'
);
SET @ddl = IF(@col_exists = 0,
    CONCAT(
        'ALTER TABLE kb_eval_task ',
        "ADD COLUMN gate_status VARCHAR(32) NOT NULL DEFAULT 'none' COMMENT '质量门禁结果：none/pass/fail/insufficient-sample/report_only', ",
        "ADD COLUMN gate_report_json JSON NULL COMMENT '门禁评估报告（verdict/violations/阈值明细）'"
    ),
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
