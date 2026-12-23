package com.airag.controller;

import com.airag.application.kb.KnowledgeBaseQueryUseCase;
import com.airag.common.response.PageVO;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.kb.vo.KnowledgeBaseSummaryVO;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.ApiKeyEntity;
import com.airag.infrastructure.entity.ApiKeyScope;
import com.airag.infrastructure.repository.ApiKeyRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 团队级 API Key 管理接口（V1.72）。
 *
 * <p>一套 Key 同时服务 API 推送（X-API-Key）与 MCP / 跨系统问答（Authorization: Bearer sk-rag-xxx）。
 * 权限由 capabilities（细粒度能力）+ kbIds（知识库白名单）共同决定，从 DB 实时生效。
 * 仅团队 owner/admin 或平台管理员可见/可签发/可吊销，列表只返回当前团队的 Key。</p>
 */
@RestController
@RequestMapping("/rag/api-keys")
public class ApiKeyController {

    private static final Logger LOGGER = LoggerFactory.getLogger(ApiKeyController.class);

    private final ApiKeyRepository apiKeyRepository;
    private final KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase;
    private final UnifiedIdentityProvider unifiedIdentityProvider;

    public ApiKeyController(ApiKeyRepository apiKeyRepository,
                            KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase,
                            UnifiedIdentityProvider unifiedIdentityProvider) {
        this.apiKeyRepository = apiKeyRepository;
        this.knowledgeBaseQueryUseCase = knowledgeBaseQueryUseCase;
        this.unifiedIdentityProvider = unifiedIdentityProvider;
    }

    /** 创建请求体。 */
    public static class CreateRequest {
        private String name;
        private Integer expiresInDays;
        private List<String> capabilities;
        private List<String> kbIds;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public Integer getExpiresInDays() { return expiresInDays; }
        public void setExpiresInDays(Integer expiresInDays) { this.expiresInDays = expiresInDays; }
        public List<String> getCapabilities() { return capabilities; }
        public void setCapabilities(List<String> capabilities) { this.capabilities = capabilities; }
        public List<String> getKbIds() { return kbIds; }
        public void setKbIds(List<String> kbIds) { this.kbIds = kbIds; }
    }

    private boolean canManage() {
        return PermissionHelper.isTeamAdmin();
    }

    /** 当前管理的作用域团队 ID：平台 admin 为 null（跨团队列表），团队管理员为本团队。 */
    private Long scopeTeamId() {
        if (PermissionHelper.isPlatformAdmin()) {
            return null;
        }
        return PermissionHelper.getCurrentUserTeamId();
    }

    /**
     * 签发/吊销 Key 时归属的团队：始终取"当前工作空间"。
     *
     * <p>平台管理员在列表里跨团队看（scopeTeamId 返回 null），但签发/吊销必须落到
     * 明确团队，否则会产生无归属的孤儿 Key。团队管理员与当前工作空间一致。</p>
     */
    private Long currentWorkspaceTeamId() {
        return unifiedIdentityProvider.getCurrentTeamId();
    }

    /** 可选能力清单 + 当前团队可选知识库（供创建表单渲染）。 */
    @GetMapping("/metadata")
    public ApiResponse<Map<String, Object>> metadata() {
        if (!canManage()) {
            return ApiResponse.fail("403", "仅团队管理员可管理 API Key", TraceIdHolder.getOrCreate());
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("capabilities", describeCapabilities());
        data.put("knowledgeBases", listTeamKbs());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    /** 列出当前团队的 Key。 */
    @GetMapping
    public ApiResponse<List<Map<String, Object>>> list() {
        if (!canManage()) {
            return ApiResponse.fail("403", "仅团队管理员可管理 API Key", TraceIdHolder.getOrCreate());
        }
        Long teamId = scopeTeamId();
        List<Map<String, Object>> result = new ArrayList<>();
        for (ApiKeyEntity e : apiKeyRepository.findByTeam(teamId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", e.getId());
            m.put("name", e.getName());
            m.put("prefix", e.getPrefix());
            m.put("status", e.getStatus());
            m.put("teamId", e.getTeamId());
            m.put("expiresAt", e.getExpiresAt());
            m.put("scopes", e.getScopes());
            m.put("capabilities", splitToList(e.getCapabilities()));
            m.put("fullAccess", Boolean.TRUE.equals(e.getFullAccess()));
            m.put("kbIds", splitToList(e.getKbIds()));
            m.put("lastUsedAt", e.getLastUsedAt());
            m.put("createdAt", e.getCreatedAt());
            result.add(m);
        }
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /** 创建团队 Key。 */
    @PostMapping
    public ApiResponse<Map<String, Object>> create(@RequestBody CreateRequest req) {
        if (!canManage()) {
            return ApiResponse.fail("403", "仅团队管理员可签发 API Key", TraceIdHolder.getOrCreate());
        }
        Long userId = PermissionHelper.getCurrentUserId();
        if (userId == null) {
            return ApiResponse.fail("401", "未获取到当前用户", TraceIdHolder.getOrCreate());
        }
        Long teamId = currentWorkspaceTeamId();
        // 必须有明确的当前工作空间团队，避免产生孤儿 key
        if (teamId == null) {
            return ApiResponse.fail("400", "请先选择团队再创建 API Key", TraceIdHolder.getOrCreate());
        }
        String name = req.getName() == null || req.getName().isBlank()
                ? "API Key " + java.time.LocalDate.now() : req.getName().trim();

        String capabilities = req.getCapabilities() == null || req.getCapabilities().isEmpty()
                ? ApiKeyScope.DEFAULT_CAPABILITIES
                : String.join(",", req.getCapabilities().stream().filter(s -> s != null && !s.isBlank()).toList());
        String kbIds = req.getKbIds() == null || req.getKbIds().isEmpty()
                ? null : String.join(",", req.getKbIds().stream().filter(s -> s != null && !s.isBlank()).toList());

        LOGGER.info("【API Key】创建团队Key | name={} | teamId={} | userId={} | expiresInDays={} | capabilities={} | kbIds={}",
                name, teamId, userId, req.getExpiresInDays(), capabilities, kbIds);
        ApiKeyEntity entity = apiKeyRepository.create(
                name, userId, teamId, req.getExpiresInDays(), null, capabilities, kbIds, false);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", entity.getId());
        result.put("name", entity.getName());
        result.put("teamId", entity.getTeamId());
        result.put("apiKey", entity.getApiKey());
        result.put("capabilities", splitToList(entity.getCapabilities()));
        result.put("kbIds", splitToList(entity.getKbIds()));
        result.put("expiresAt", entity.getExpiresAt());
        result.put("hint", "该 Key 可用于 X-API-Key 推送，或 Authorization: Bearer 调用 MCP。明文仅展示一次，请立即保存。");
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /** 吊销当前团队的 Key（跨团队吊销返回 403）。 */
    @DeleteMapping("/{keyId}")
    public ApiResponse<Void> revoke(@PathVariable Long keyId) {
        if (!canManage()) {
            return ApiResponse.fail("403", "仅团队管理员可管理 API Key", TraceIdHolder.getOrCreate());
        }
        Long teamId = currentWorkspaceTeamId();
        boolean hit = apiKeyRepository.revokeByIdAndTeam(keyId, teamId);
        if (!hit) {
            return ApiResponse.fail("403", "无权吊销该 Key 或 Key 不存在", TraceIdHolder.getOrCreate());
        }
        LOGGER.info("【API Key】吊销团队Key | keyId={} | teamId={}", keyId, teamId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    // ==================== 内部辅助 ====================

    private List<Map<String, Object>> describeCapabilities() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (String cap : ApiKeyScope.ALL_CAPABILITIES) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", cap);
            m.put("label", capabilityLabel(cap));
            m.put("description", capabilityDescription(cap));
            m.put("default", ApiKeyScope.DEFAULT_CAPABILITIES.contains(cap));
            list.add(m);
        }
        return list;
    }

    private String capabilityLabel(String cap) {
        return switch (cap) {
            case ApiKeyScope.CAP_RETRIEVE -> "语义检索 / 图谱分析";
            case ApiKeyScope.CAP_CHAT -> "知识问答";
            case ApiKeyScope.CAP_READ_ITEMS -> "读取知识对象 / 分块 / 标签";
            case ApiKeyScope.CAP_LIST_KBS -> "知识库列表";
            case ApiKeyScope.CAP_INGEST -> "写入知识 / API 推送";
            case ApiKeyScope.CAP_ASK -> "需求对齐通道";
            case ApiKeyScope.CAP_READ_MODELS -> "模型配置查询";
            case ApiKeyScope.CAP_SYSTEM -> "健康检查";
            default -> cap;
        };
    }

    /** 每个能力的人话解释，供前端能力勾选处 tooltip 悬浮展示。 */
    private String capabilityDescription(String cap) {
        return switch (cap) {
            case ApiKeyScope.CAP_RETRIEVE -> "按语义相似度检索知识片段、做知识图谱关联分析，供 RAG 问答和自主检索使用。";
            case ApiKeyScope.CAP_CHAT -> "基于知识库回答问题：调用方可带着问题直接向知识库提问，拿回带引用的答案。";
            case ApiKeyScope.CAP_READ_ITEMS -> "读取知识对象、分块和标签的明细内容，用于查看已经入库的数据。";
            case ApiKeyScope.CAP_LIST_KBS -> "列出本团队可访问的知识库清单，方便调用方知道有哪些库可以查、可以写。";
            case ApiKeyScope.CAP_INGEST -> "向知识库写入或推送知识（X-API-Key 推送）。写入类能力，按需勾选。";
            case ApiKeyScope.CAP_ASK -> "AI 对 AI 的需求对齐通道：外部 AI 通过 ragAsk / ragGetReply 直接询问平台支持哪些能力、某个需求是否已被覆盖。普通知识问答不需要它，一般不勾。";
            case ApiKeyScope.CAP_READ_MODELS -> "查询团队已配置的模型列表，便于调用方了解当前可用的 LLM / Embedding 模型。";
            case ApiKeyScope.CAP_SYSTEM -> "健康检查等系统状态查询接口，用于探测服务是否存活。";
            default -> "该能力的用途说明。";
        };
    }

    private List<Map<String, Object>> listTeamKbs() {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            // 平台 admin 不限团队；团队管理员按本团队过滤
            Long teamId = scopeTeamId();
            PageVO<KnowledgeBaseSummaryVO> page = knowledgeBaseQueryUseCase.listPage(
                    teamId, null, "active", null, 1, 500);
            for (KnowledgeBaseSummaryVO kb : page.getList()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", String.valueOf(kb.getId()));
                m.put("name", kb.getKbName());
                m.put("code", kb.getKbCode());
                out.add(m);
            }
        } catch (Exception e) {
            LOGGER.warn("【API Key】加载可选知识库失败", e);
        }
        return out;
    }

    private static List<String> splitToList(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return out;
        }
        for (String s : raw.split(",")) {
            if (!s.isBlank()) {
                out.add(s.trim());
            }
        }
        return out;
    }
}
