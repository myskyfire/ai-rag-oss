package com.airag.domain.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 团队 / 知识库成员角色（四档）。
 *
 * <p>四档语义（对应《知识库角色权限体系对标与审批流设计建议》§7）：
 * OWNER=团队资产归属（唯一、可转让/解散/任命 ADMIN）；ADMIN=日常管理（审批/配开关/管成员，
 * 但不能任命 ADMIN）；MEMBER=创作内容（审批开启时上传进 in_review）；READONLY=只读消费（可提问不可上传）。</p>
 *
 * <p>权限判定一律走 {@link #atLeast(MemberRole)} 等级比较，禁止业务代码散落
 * {@code role.equals("admin")}——那是 WeKnora 自承最常见的 RBAC bug 来源。
 * 只读档 code 沿用历史值 {@code readonly}（即设计中的 VIEWER），避免存量数据迁移。</p>
 */
public enum MemberRole {
    READONLY("readonly", "只读", 10),
    MEMBER("member", "成员", 20),
    ADMIN("admin", "管理员", 30),
    OWNER("owner", "拥有者", 40);

    @EnumValue
    @JsonValue
    private final String code;
    private final String label;
    private final int level;

    MemberRole(String code, String label, int level) {
        this.code = code;
        this.label = label;
        this.level = level;
    }

    public String getCode() { return code; }
    public String getLabel() { return label; }
    public int getLevel() { return level; }

    /** 当前角色等级是否 >= 要求角色等级（RBAC 统一判定入口）。 */
    public boolean atLeast(MemberRole required) {
        return required != null && this.level >= required.level;
    }

    /** 是否为 ADMIN 及以上（含 OWNER）——审批、配开关、管成员的门槛。 */
    public boolean isAdminPlus() {
        return this.atLeast(ADMIN);
    }

    /** 严格解析：未知角色码抛异常，用于入库写入场景。 */
    public static MemberRole fromCode(String code) {
        for (MemberRole t : values()) {
            if (code != null && t.code.equalsIgnoreCase(code)) {
                return t;
            }
        }
        throw new IllegalArgumentException("Unknown MemberRole: " + code);
    }

    /** 安全解析：未知/空角色码返回 null，用于判态场景（调用方 fail-closed）。 */
    public static MemberRole fromCodeOrNull(String code) {
        for (MemberRole t : values()) {
            if (code != null && t.code.equalsIgnoreCase(code)) {
                return t;
            }
        }
        return null;
    }
}
