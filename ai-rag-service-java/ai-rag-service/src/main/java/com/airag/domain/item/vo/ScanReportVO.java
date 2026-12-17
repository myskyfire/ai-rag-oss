package com.airag.domain.item.vo;

import java.util.List;
import java.util.Map;

/**
 * 上传预审扫描报告摘要（方案乙：上传后确认卡）。
 *
 * <p>随上传响应返回给前端：命中问题（{@code needsConfirm=true}）时前端必须弹确认卡，
 * 用户选择 continue/cancel 后才推进后续流程。报告全文另可通过
 * {@code GET /rag/review/{itemId}/scan-report} 查询（含确认人/确认时间）。</p>
 */
public class ScanReportVO {

    private Long itemId;
    /** clean / suspicious / duplicate。 */
    private String verdict;
    /** 是否需要上传者确认（verdict=suspicious）。 */
    private boolean needsConfirm;
    /** 问题清单：[{type, severity, message, score}]。 */
    private List<Map<String, Object>> findings;
    /** 当前确认动作：uploaded(待确认) / continue / cancel；无报告时为 null。 */
    private String confirmAction;

    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }
    public String getVerdict() { return verdict; }
    public void setVerdict(String verdict) { this.verdict = verdict; }
    public boolean isNeedsConfirm() { return needsConfirm; }
    public void setNeedsConfirm(boolean needsConfirm) { this.needsConfirm = needsConfirm; }
    public List<Map<String, Object>> getFindings() { return findings; }
    public void setFindings(List<Map<String, Object>> findings) { this.findings = findings; }
    public String getConfirmAction() { return confirmAction; }
    public void setConfirmAction(String confirmAction) { this.confirmAction = confirmAction; }
}
