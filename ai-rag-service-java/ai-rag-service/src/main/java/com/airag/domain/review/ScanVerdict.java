package com.airag.domain.review;

/**
 * 预审扫描裁决结果（V2 审批与入库解耦）。
 *
 * <p>扫描服务（阶段三）在上传后产出本裁决，作为审批判态的输入。审批开关（团队
 * {@code reviewRequired}）是根开关，扫描裁决只决定「免审模式下是否强制转人工审批」，
 * 二者正交：</p>
 * <ul>
 *   <li>开关 ON：无论扫描裁决为何，一律走 in_review 人工审批；</li>
 *   <li>开关 OFF + {@link #CLEAN}：自动放行，直接 published 入库；</li>
 *   <li>开关 OFF + {@link #SUSPICIOUS}：强制转 in_review，无视免审策略；</li>
 *   <li>{@link #DUPLICATE}：硬卡，不允许上传（对管理员同样生效）；判态返回 {@link #BLOCKED_CODE} 兜底；</li>
 *   <li>管理员上传：豁免的是「转审批」（SUSPICIOUS 时本人确认后直接入库、责任自负），
 *       但不豁免 DUPLICATE 硬卡。</li>
 * </ul>
 *
 * @since V2
 */
public enum ScanVerdict {
    /** 扫描无问题，可自动放行。 */
    CLEAN,
    /** 扫描命中可疑项（相似度过高/版本偏低/低质/乱码等），免审模式下强制转人工审批。 */
    SUSPICIOUS,
    /** 100% 重复或严重损坏，硬卡，不允许上传。 */
    DUPLICATE;

    /** 判态返回的硬卡状态码（非法 review_status），调用方据此拒绝上传。 */
    public static final String BLOCKED_CODE = "blocked_by_scan";

    /** 落库用的小写 code。 */
    public String getCode() { return name().toLowerCase(); }

    public boolean isBlocked() { return this == DUPLICATE; }
    public boolean needsReview() { return this == SUSPICIOUS; }
}
