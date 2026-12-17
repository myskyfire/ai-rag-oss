package com.airag.domain.item.vo;

/**
 * 高风险异步写接口返回体。
 *
 * @author Copilot
 * @since 2026-06-23
 */
public class AsyncOperationResultVO {

    private String requestStatus;
    private String operation;
    private String resourceType;
    private Long resourceId;
    /** 文档稳定身份；页面上传和 API 创建由服务端生成，外部导入则等于外部 ID。 */
    private String docKey;
    private AsyncTaskRefVO task;
    private ResourceStateVO resourceState;
    private NextActionVO nextAction;
    /** 预审扫描报告摘要（方案乙：命中问题时前端据此弹确认卡）；无扫描时为 null。 */
    private ScanReportVO scanReport;

    public String getRequestStatus() {
        return requestStatus;
    }

    public void setRequestStatus(String requestStatus) {
        this.requestStatus = requestStatus;
    }

    public String getOperation() {
        return operation;
    }

    public void setOperation(String operation) {
        this.operation = operation;
    }

    public String getResourceType() {
        return resourceType;
    }

    public void setResourceType(String resourceType) {
        this.resourceType = resourceType;
    }

    public Long getResourceId() {
        return resourceId;
    }

    public void setResourceId(Long resourceId) {
        this.resourceId = resourceId;
    }

    public String getDocKey() {
        return docKey;
    }

    public void setDocKey(String docKey) {
        this.docKey = docKey;
    }

    public AsyncTaskRefVO getTask() {
        return task;
    }

    public void setTask(AsyncTaskRefVO task) {
        this.task = task;
    }

    public ResourceStateVO getResourceState() {
        return resourceState;
    }

    public void setResourceState(ResourceStateVO resourceState) {
        this.resourceState = resourceState;
    }

    public NextActionVO getNextAction() {
        return nextAction;
    }

    public void setNextAction(NextActionVO nextAction) {
        this.nextAction = nextAction;
    }

    public ScanReportVO getScanReport() { return scanReport; }
    public void setScanReport(ScanReportVO scanReport) { this.scanReport = scanReport; }
}