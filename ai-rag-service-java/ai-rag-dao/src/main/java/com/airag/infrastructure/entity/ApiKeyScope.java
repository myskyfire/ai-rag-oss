package com.airag.infrastructure.entity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * API Key 细粒度权限模型（对标 WeKnora TenantAPIKeyScope）。
 *
 * <p>三层叠加：
 * <ol>
 *   <li>{@code full_access}：全量凭证开关。存量 key 为 true，跳过一切能力校验；</li>
 *   <li>{@code capabilities}：细粒度能力清单（读/写/管理严格分离）；</li>
 *   <li>{@code kb_ids}：知识库白名单，叠加在能力之上做二次收窄。</li>
 * </ol>
 *
 * <p>兼容约定：capabilities 为空 = 全权限放行（存量 key）；kb_ids 为空 = 全部知识库。
 * 这保证 V1.72.0 迁移前后存量 key 行为不变。
 */
public final class ApiKeyScope {

    // ---- 能力常量（对应 MCP 工具分组 + HTTP 接口） ----
    /** 语义检索 / 图谱分析：ragSearch / ragGraphQuery */
    public static final String CAP_RETRIEVE = "retrieve";
    /** RAG 问答（先检索再生成）：ragAnswer */
    public static final String CAP_CHAT = "chat";
    /** 读取知识对象：ragGetItem / ragGetItemChunks / ragListTags / ragListFolderItems */
    public static final String CAP_READ_ITEMS = "read_items";
    /** 知识库发现：ragListKbs */
    public static final String CAP_LIST_KBS = "list_kbs";
    /** 写入知识：ragCreateTextItem + api-push 推送 */
    public static final String CAP_INGEST = "ingest";
    /** 需求对齐通道：ragAsk / ragGetReply */
    public static final String CAP_ASK = "ask";
    /** 模型信息查询：ragListModels / ragGetModel */
    public static final String CAP_READ_MODELS = "read_models";
    /** 系统健康检查：ragSystemHealth */
    public static final String CAP_SYSTEM = "system";

    /** 全部能力，按展示顺序（供前端勾选渲染）。 */
    public static final List<String> ALL_CAPABILITIES = List.of(
            CAP_RETRIEVE, CAP_CHAT, CAP_READ_ITEMS, CAP_LIST_KBS,
            CAP_INGEST, CAP_ASK, CAP_READ_MODELS, CAP_SYSTEM);

    /** 新建 key 的默认能力：只读 + 问答 + 发现，写入类（ingest/ask）需显式勾选。 */
    public static final String DEFAULT_CAPABILITIES = String.join(",",
            CAP_RETRIEVE, CAP_CHAT, CAP_READ_ITEMS, CAP_LIST_KBS,
            CAP_READ_MODELS, CAP_SYSTEM);

    private final boolean fullAccess;
    private final Set<String> capabilities;
    /** null = 未限制（全部知识库）；非 null（含空集）= 仅白名单内。 */
    private final Set<Long> allowedKbIds;

    private ApiKeyScope(boolean fullAccess, Set<String> capabilities, Set<Long> allowedKbIds) {
        this.fullAccess = fullAccess;
        this.capabilities = capabilities;
        this.allowedKbIds = allowedKbIds;
    }

    /** 由实体构建 Scope；实体为 null 时返回全量 scope（内部调用方无 key 约束）。 */
    public static ApiKeyScope of(ApiKeyEntity entity) {
        if (entity == null) {
            return new ApiKeyScope(true, Set.of(), null);
        }
        boolean full = Boolean.TRUE.equals(entity.getFullAccess())
                || isBlank(entity.getCapabilities());
        Set<String> caps = parseLongsAsStrings(entity.getCapabilities());
        Set<Long> kbIds = parseKbIds(entity.getKbIds());
        return new ApiKeyScope(full, caps, kbIds);
    }

    /** 是否具备指定能力。 */
    public boolean hasCapability(String capability) {
        if (capability == null || capability.isBlank()) {
            return true;
        }
        if (fullAccess) {
            return true;
        }
        if (capabilities.isEmpty()) {
            return true; // 兜底：解析不到任何能力时视为全权限（保守放行存量）
        }
        return capabilities.contains("*") || capabilities.contains(capability);
    }

    /** 是否允许访问指定知识库。 */
    public boolean allowsKb(Long kbId) {
        if (allowedKbIds == null) {
            return true; // 未声明白名单 = 全部
        }
        if (kbId == null) {
            return false; // 已声明白名单但调用方未指定库：保守拒绝，防止越权捞全库
        }
        return allowedKbIds.contains(kbId);
    }

    /** 将一组知识库 ID 收敛到白名单内（用于列表/检索入参过滤）。 */
    public List<Long> filterKbs(Collection<Long> kbIds) {
        if (kbIds == null || kbIds.isEmpty()) {
            return allowedKbIds == null ? List.of() : new ArrayList<>(allowedKbIds);
        }
        if (allowedKbIds == null) {
            return new ArrayList<>(kbIds);
        }
        return kbIds.stream().filter(allowedKbIds::contains).collect(Collectors.toList());
    }

    /** 白名单（未限制时返回 null）。 */
    public Set<Long> getAllowedKbIds() {
        return allowedKbIds == null ? null : new LinkedHashSet<>(allowedKbIds);
    }

    public boolean isFullAccess() {
        return fullAccess;
    }

    public Set<String> getCapabilities() {
        return new LinkedHashSet<>(capabilities);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static Set<String> parseLongsAsStrings(String raw) {
        if (isBlank(raw)) {
            return new LinkedHashSet<>();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static Set<Long> parseKbIds(String raw) {
        if (isBlank(raw)) {
            return null; // 未声明白名单
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (String part : raw.split(",")) {
            String s = part.trim();
            if (s.isEmpty()) {
                continue;
            }
            try {
                ids.add(Long.parseLong(s));
            } catch (NumberFormatException ignored) {
                // 非法 ID 忽略，不放大权限
            }
        }
        return ids; // 可能为空集 = 全部拒绝
    }
}
