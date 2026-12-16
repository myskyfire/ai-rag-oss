-- ═══════════════════════════════════════════════════════════════════════════
-- V1.41.0 修复任务时区错乱 + 支持「已忽略」状态
--
-- 背景：历史上 Python Worker 用 UTC_TIMESTAMP() 写 kb_task 的
--   started_at / finished_at / heartbeat_at / next_retry_time，
--   而 Java 侧与 DB 默认值用本地时间（CURRENT_TIMESTAMP / LocalDateTime.now()）。
--   导致同一任务里 finished_at/started_at 比 created_at 早约 8 小时，
--   页面展示与 Java 超时补偿判断均出错。
--
-- 代码侧已统一为本地时间（Python 改用 NOW()/datetime.now()，不再写 UTC）。
-- 本脚本把历史 UTC 误写的数据一次性 +8 小时纠正，判据是「时间早于本任务 created_at」——
--   任务的开始/心跳/重试时间不可能早于创建时间，因此命中的必是 UTC 误写。
--   脚本幂等：执行后这些字段不再早于 created_at，重复执行不会二次偏移。
--
-- 注意：执行前请备份 kb_task 表。JSql 环境下可逐条执行。
-- ═══════════════════════════════════════════════════════════════════════════

-- 1) started_at：早于 created_at 的按 UTC 误写 +8 小时
UPDATE kb_task
SET started_at = DATE_ADD(started_at, INTERVAL 8 HOUR)
WHERE started_at IS NOT NULL
  AND started_at < created_at;

-- 2) finished_at：早于 created_at 的按 UTC 误写 +8 小时
UPDATE kb_task
SET finished_at = DATE_ADD(finished_at, INTERVAL 8 HOUR)
WHERE finished_at IS NOT NULL
  AND finished_at < created_at;

-- 3) heartbeat_at：早于 created_at 的按 UTC 误写 +8 小时
UPDATE kb_task
SET heartbeat_at = DATE_ADD(heartbeat_at, INTERVAL 8 HOUR)
WHERE heartbeat_at IS NOT NULL
  AND heartbeat_at < created_at;

-- 4) next_retry_time：早于 created_at 的按 UTC 误写 +8 小时
UPDATE kb_task
SET next_retry_time = DATE_ADD(next_retry_time, INTERVAL 8 HOUR)
WHERE next_retry_time IS NOT NULL
  AND next_retry_time < created_at;

-- 5) ignored 状态无需改表字段：task_status 是 VARCHAR(32)，
--    直接写入 'ignored' 即可；此处仅补充索引注释，无需 DDL。

-- 校验：执行后应无「时间早于 created_at」的残留（下方查询应返回 0 行）
-- SELECT task_code, created_at, started_at, finished_at
-- FROM kb_task
-- WHERE (started_at IS NOT NULL AND started_at < created_at)
--    OR (finished_at IS NOT NULL AND finished_at < created_at)
--    OR (heartbeat_at IS NOT NULL AND heartbeat_at < created_at);
