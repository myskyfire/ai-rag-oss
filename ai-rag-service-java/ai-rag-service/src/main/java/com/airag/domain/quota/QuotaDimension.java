package com.airag.domain.quota;

/**
 * 配额维度。
 *
 * <p>只保留一个维度：团队存储容量。中台为业务方提供存储但不无限买单——
 * 每个团队默认 10GB 额度由中台承担，超额需团队自行承担费用，故超额时硬拦截上传。
 * 知识库数 / 文档数 / 日上传次数等无实际资源约束意义的维度已移除。</p>
 */
public enum QuotaDimension {

    /** 团队存储字节：scope=team，用量 = 该团队所有 KB 下未删除条目关联 file_size 之和。 */
    TEAM_STORAGE_BYTES(Scope.TEAM, "团队存储额度");

    /** 维度的统计范围。 */
    public enum Scope {
        TEAM,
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
