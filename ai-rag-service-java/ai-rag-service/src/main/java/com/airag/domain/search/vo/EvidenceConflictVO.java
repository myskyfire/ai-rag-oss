package com.airag.domain.search.vo;

import java.util.List;

/**
 * 证据冲突标注：同一轮授权上下文中相互矛盾的主张，或答案中显式声明的冲突。
 *
 * <p>fields:
 * <ul>
 *   <li>markers — 冲突双方/多方的引用标记，如 ["S1", "S3"]；</li>
 *   <li>reason — 冲突点简述（不含 chunk 原文，避免越权泄露）；</li>
 *   <li>source — llm_review（独立复核）/ answer_declared（答案显式声明）。</li>
 * </ul>
 */
public class EvidenceConflictVO {

    /** 由独立轻量复核发现。 */
    public static final String SOURCE_LLM_REVIEW = "llm_review";
    /** 由答案文本中的显式冲突表述标注。 */
    public static final String SOURCE_ANSWER_DECLARED = "answer_declared";

    private List<String> markers;
    private String reason;
    private String source;

    public EvidenceConflictVO() {
    }

    public EvidenceConflictVO(List<String> markers, String reason, String source) {
        this.markers = markers;
        this.reason = reason;
        this.source = source;
    }

    public List<String> getMarkers() { return markers; }
    public void setMarkers(List<String> markers) { this.markers = markers; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
}
