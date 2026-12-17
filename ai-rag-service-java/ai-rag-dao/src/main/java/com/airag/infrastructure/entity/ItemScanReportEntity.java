package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 上传预审扫描报告（V2 审批与入库解耦），对应 kb_item_scan_report 表。
 *
 * <p>扫描报告与向量索引完全分离：报告只是审批决策与上传者确认的输入，
 * 不触碰检索可见性（可见性仍由 review_status=published 唯一决定）。</p>
 */
@TableName("kb_item_scan_report")
public class ItemScanReportEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long itemId;
    private Long kbId;
    /** 裁决：clean / suspicious / duplicate（见 ScanVerdict）。 */
    private String verdict;
    /** 问题清单 JSON。 */
    private String findingsJson;
    private String scanVersion;
    /** 上传者确认信息（可溯源）。 */
    private Long confirmedBy;
    private LocalDateTime confirmedAt;
    private String confirmAction;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getVerdict() { return verdict; }
    public void setVerdict(String verdict) { this.verdict = verdict; }
    public String getFindingsJson() { return findingsJson; }
    public void setFindingsJson(String findingsJson) { this.findingsJson = findingsJson; }
    public String getScanVersion() { return scanVersion; }
    public void setScanVersion(String scanVersion) { this.scanVersion = scanVersion; }
    public Long getConfirmedBy() { return confirmedBy; }
    public void setConfirmedBy(Long confirmedBy) { this.confirmedBy = confirmedBy; }
    public LocalDateTime getConfirmedAt() { return confirmedAt; }
    public void setConfirmedAt(LocalDateTime confirmedAt) { this.confirmedAt = confirmedAt; }
    public String getConfirmAction() { return confirmAction; }
    public void setConfirmAction(String confirmAction) { this.confirmAction = confirmAction; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
