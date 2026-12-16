-- ═══════════════════════════════════════════════════════════════════════════
-- V1.40.0 任务阶段时间线（文档解析 trace）
--
-- 背景：用户上传文档后需要看到真实的分阶段进度（解析/清洗/分块/向量化/索引），
-- 而 kb_task 只有全局状态、progress 由状态硬编码（0/50/100），无法反映真实进度。
-- 本表记录 Python Worker 在 ingest 管线各阶段主动上报的事件：
--   - 每个 (task_code, stage) 唯一，重复上报幂等更新（running → success/failed）
--   - started_at / finished_at / duration_ms 支撑 WeKnora 式「阶段耗时」时间线
--   - metrics_json 存块数/向量数等非敏感统计，不存正文与凭据
--   - error_code / error_message 受控展示，供失败卡片定位阶段原因
--
-- 权限：阶段事件随任务走；查询接口按 item 归属（createdBy/ownerId/teamId）隔离，
-- 全局任务中心仍为管理员专属。
-- ═══════════════════════════════════════════════════════════════════════════

CREATE TABLE IF NOT EXISTS kb_task_stage (
    id              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    task_code       VARCHAR(128) NOT NULL COMMENT '任务编码，关联 kb_task.task_code',
    stage           VARCHAR(32)  NOT NULL COMMENT '阶段码: queued/download/parse/clean/chunk/embed/index/finalize',
    stage_order     INT          NOT NULL DEFAULT 0 COMMENT '阶段序号，用于时间线排序',
    stage_status    VARCHAR(16)  NOT NULL DEFAULT 'running' COMMENT '阶段状态: running/success/failed/skipped',
    progress        INT          NOT NULL DEFAULT 0 COMMENT '阶段内进度 0-100',
    overall_progress INT         NOT NULL DEFAULT 0 COMMENT '整体进度 0-100（按阶段权重换算）',
    metrics_json    TEXT         NULL COMMENT '阶段统计JSON（块数/向量数/字符数等），不含正文',
    error_code      VARCHAR(64)  NULL COMMENT '受控错误码',
    error_message   VARCHAR(512) NULL COMMENT '受控错误摘要，不回传堆栈',
    started_at      DATETIME     NULL COMMENT '阶段开始时间',
    finished_at     DATETIME     NULL COMMENT '阶段结束时间',
    duration_ms     BIGINT       NULL COMMENT '阶段耗时毫秒',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_task_stage (task_code, stage),
    KEY idx_task_order (task_code, stage_order)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='任务阶段时间线（文档解析trace）';
