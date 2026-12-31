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
    /** 增量同步水位游标预留位：kb_data_source.sync_cursor 已建表，内置连接器为单文档源，尚未产出/回写游标。 */
    INCREMENTAL("incremental"),
    /** 支持源端 ACL：需填写外部身份映射，检索时做文档级 fail-closed 过滤。 */
    ACL("acl"),
    /** 支持删除对账：经认证的 worker inventory 产出 currentRefs，走 sync-preview 审批后清理源端已删文档。 */
    DELETE_RECONCILE("delete_reconcile"),
    /** 事件驱动同步（webhook 触发）能力预留位；当前无入站 webhook 接线，内置连接器不得声明。 */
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
