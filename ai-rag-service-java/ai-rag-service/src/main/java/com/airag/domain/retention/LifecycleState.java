package com.airag.domain.retention;

/**
 * 条目生命周期状态（能力 3）。
 *
 * <p>与 {@code kb_item.status} 的关系：<b>两者正交，不要混用</b>。</p>
 * <ul>
 *   <li>{@code status} 描述「这条数据本身处于什么处理阶段」——draft/active/parsing/failed/deleted。</li>
 *   <li>{@code lifecycleState} 描述「治理策略对这条数据做了什么」——正常/归档/待清理。</li>
 * </ul>
 *
 * <p>一个条目可以同时是 {@code status=active} + {@code lifecycleState=archived}，
 * 语义是「数据完好、只是被归档策略从默认检索范围里挪出去了」。若把两者合并成一列，
 * 这个组合态就无法表达。</p>
 */
public enum LifecycleState {

    /** 正常：可被检索、可被列表查询。 */
    ACTIVE("active", "正常"),

    /**
     * 已归档：数据与索引都保留，仅从默认检索范围排除。
     *
     * <p>恢复归档不需要重建索引——这正是方案验收标准 2 的要求。归档只改一列状态，
     * 不动 Qdrant/OpenSearch/Neo4j 中的任何数据。</p>
     */
    ARCHIVED("archived", "已归档"),

    /**
     * 待清理：已过保留期或回收站宽限期，等待物理清理副本。
     *
     * <p>进入此状态后仍可恢复（宽限期内），只有当清理任务真正把索引和文件删掉
     * 才算终结。</p>
     */
    PENDING_PURGE("pending_purge", "待清理");

    private final String code;
    private final String label;

    LifecycleState(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String getCode() {
        return code;
    }

    public String getLabel() {
        return label;
    }

    /**
     * 按 code 解析，未知值回退 {@link #ACTIVE}。
     *
     * <p>回退到 ACTIVE 而不是抛异常：历史数据或人工改库都可能留下脏值，
     * 把「读不懂的状态」当成「正常」比当成「归档」安全得多——后者会导致
     * 大量文档突然从检索结果里消失。</p>
     */
    public static LifecycleState fromCode(String code) {
        if (code == null || code.isBlank()) {
            return ACTIVE;
        }
        String normalized = code.trim().toLowerCase();
        for (LifecycleState state : values()) {
            if (state.code.equals(normalized)) {
                return state;
            }
        }
        return ACTIVE;
    }
}
