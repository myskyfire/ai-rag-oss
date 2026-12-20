package com.airag.application.datasource.spi;

/**
 * 数据源连接器能力声明。
 *
 * <p>注册表与控制面据此决定 UI 是否放开某个选项、是否执行对应的同步步骤，
 * 避免"声明不支持却调用"的隐式失败。能力名与 Python 执行面 BaseConnector.CAPABILITIES 对齐。</p>
 *
 * @author Copilot
 * @since 2026-12-18
 */
public enum Capability {
    /** 支持增量同步：可用 source_sync_run.sync_cursor 传递水位游标。 */
    INCREMENTAL("incremental"),
    /** 支持源端 ACL：需填写外部身份映射，检索时做文档级 fail-closed 过滤。 */
    ACL("acl"),
    /** 支持删除对账：discover 返回全量 currentRefs，可软删源端已删文档。 */
    DELETE_RECONCILE("delete_reconcile"),
    /** 支持事件驱动同步（webhook 触发），sync_mode 可选 webhook。 */
    WEBHOOK("webhook"),
    /** 可同步：允许 triggerSync 派发任务；纯导入型源（如一次性 URL 导入）可不含此能力。 */
    SYNCABLE("syncable");

    private final String code;

    Capability(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
