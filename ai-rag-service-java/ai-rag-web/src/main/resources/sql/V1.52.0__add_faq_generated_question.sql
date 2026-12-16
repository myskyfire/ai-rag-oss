-- 索引期自动生成的候选问句（chunk 问题生成）
-- 默认关闭，由 KB 配置 enableFaqGeneration 显式开启；失败不影响主链路。
-- 与人工 kb_faq 隔离：kb_faq 是人工资产（有审核语义），自动问句需独立状态与来源追溯。
CREATE TABLE IF NOT EXISTS kb_faq_generated_question (
    id            BIGINT       NOT NULL COMMENT '雪花ID',
    kb_id         BIGINT       NOT NULL COMMENT '知识库ID',
    item_id       BIGINT       NOT NULL COMMENT '源知识条目ID',
    chunk_no      INT          NULL COMMENT '源分块序号，命中后精确定位',
    question      VARCHAR(512) NOT NULL COMMENT '自动生成的候选问句',
    source        VARCHAR(16)  NOT NULL DEFAULT 'auto' COMMENT 'auto=自动生成 / reviewed=人工审核过',
    status        VARCHAR(16)  NOT NULL DEFAULT 'draft' COMMENT 'draft/published/rejected',
    quality_score DECIMAL(3,2) NULL COMMENT '生成质量分 0.00-1.00',
    generator     VARCHAR(64)  NULL COMMENT '生成模型标识',
    hit_count     INT          NOT NULL DEFAULT 0 COMMENT '被检索命中次数',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_faq_gq_item_question (item_id, question),
    KEY idx_faq_gq_kb_status (kb_id, status, id),
    KEY idx_faq_gq_item (item_id, chunk_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='索引期自动生成的候选问句';
