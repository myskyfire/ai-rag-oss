-- V2 审批与入库解耦：上传预审扫描报告
-- 设计要点：
--   1. 每个知识条目最多一份最新扫描报告（item_id 唯一），重扫覆盖。
--   2. verdict: clean / suspicious / duplicate，对应 ScanVerdict。
--   3. findings_json 存问题清单（相似度/版本/低质/乱码等），供审批弹窗展示。
--   4. confirmed_by / confirmed_at / confirm_action 记录上传者对扫描问题的确认（可溯源）。
--   5. 扫描报告与向量索引完全分离：报告只是审批决策输入，不触碰检索。

CREATE TABLE IF NOT EXISTS kb_item_scan_report (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    item_id BIGINT NOT NULL COMMENT '知识条目ID',
    kb_id BIGINT DEFAULT NULL COMMENT '知识库ID',
    verdict VARCHAR(32) NOT NULL COMMENT '扫描裁决: clean/suspicious/duplicate',
    findings_json TEXT DEFAULT NULL COMMENT '问题清单JSON: [{type,severity,message,relatedItemId,score}]',
    scan_version VARCHAR(32) NOT NULL DEFAULT 'v1' COMMENT '扫描器版本',
    confirmed_by BIGINT DEFAULT NULL COMMENT '上传者确认人ID(可溯源)',
    confirmed_at DATETIME DEFAULT NULL COMMENT '确认时间',
    confirm_action VARCHAR(16) DEFAULT NULL COMMENT '确认动作: continue/cancel',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '扫描时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_item_scan_report_item (item_id),
    KEY idx_item_scan_report_kb (kb_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='上传预审扫描报告(V2审批解耦)';
