package com.airag.domain.quota;

/**
 * 配额维度。
 *
 * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 2「配额维度」。</p>
 *
 * <p><b>为什么用枚举而不是一堆 if</b>：每个维度的「用量来源」「上限单位」「超限错误文案」
 * 都不同，集中成枚举后，新增维度只改这里，{@link QuotaService} 不用动。</p>
 *
 * <p><b>scope 的含义</b>：部分维度按知识库计（单 KB 文档数/字节），部分按团队计
 * （KB 数量/日上传量）。判定时用 scope 决定去哪张表聚合。</p>
 */
public enum QuotaDimension {

    /** 团队下的知识库数量。scope=team，用量 = count(kb where team_id=? and status!='deleted')。 */
    TEAM_KB_COUNT(Scope.TEAM, "知识库数量"),

    /** 单个知识库的文档数量。scope=kb，用量 = count(kb_item where kb_id=? and is_deleted=0)。 */
    KB_ITEM_COUNT(Scope.KB, "文档数"),

    /** 单个知识库占用的存储字节。scope=kb，用量 = sum(kb_file_asset.file_size) 关联到该 KB 的条目。 */
    KB_STORAGE_BYTES(Scope.KB, "存储容量"),

    /** 团队当日上传次数。scope=team，用量 = count(kb_file_asset where upload_user 属于团队 and created_at>=今日零点)。 */
    TEAM_DAILY_UPLOAD_COUNT(Scope.TEAM, "今日上传次数");

    /** 维度的统计范围。 */
    public enum Scope {
        /** 按团队统计。 */
        TEAM,
        /** 按知识库统计。 */
        KB
    }

    private final Scope scope;
    private final String label;

    QuotaDimension(Scope scope, String label) {
        this.scope = scope;
        this.label = label;
    }

    public Scope getScope() {
        return scope;
    }

    public String getLabel() {
        return label;
    }
}
