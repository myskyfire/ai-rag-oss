package com.airag.controller;

import com.airag.application.kb.KnowledgeBaseQueryUseCase;
import com.airag.application.team.TeamUseCase;
import com.airag.common.audit.AppAdminAuditRecorder;
import com.airag.common.response.ApiResponse;
import com.airag.common.response.PageVO;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.kb.vo.KnowledgeBaseSummaryVO;
import com.airag.domain.team.vo.TeamMemberVO;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.ApiKeyEntity;
import com.airag.infrastructure.entity.SysAppActorEntity;
import com.airag.infrastructure.entity.SysAppEntity;
import com.airag.infrastructure.entity.SysAppIdentityEntity;
import com.airag.infrastructure.repository.ApiKeyRepository;
import com.airag.infrastructure.repository.SysAppActorRepository;
import com.airag.infrastructure.repository.SysAppIdentityRepository;
import com.airag.infrastructure.repository.SysAppRepository;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 接入应用管理接口（团队级）。
 *
 * <p>让团队管理员注册 / 编辑 / 停用外部应用，声明应用下的行为主体（数字员工 / 服务账号）
 * 与外部身份映射。全部接口要求团队 owner/admin 或平台管理员，且按 teamId 隔离。</p>
 *
 * <p>应用是"谁在调用"，API Key 是"用什么凭证"——一个应用绑一把团队 Key，撤销 Key 即切断接入。</p>
 */
@RestController
@RequestMapping("/rag/apps")
public class AppController {

    private static final Logger LOGGER = LoggerFactory.getLogger(AppController.class);

    private final SysAppRepository appRepository;
    private final SysAppActorRepository actorRepository;
    private final SysAppIdentityRepository identityRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase;
    private final TeamUseCase teamUseCase;
    private final AppAdminAuditRecorder auditRecorder;

    public AppController(SysAppRepository appRepository,
                         SysAppActorRepository actorRepository,
                         SysAppIdentityRepository identityRepository,
                         ApiKeyRepository apiKeyRepository,
                         KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase,
                         TeamUseCase teamUseCase,
                         AppAdminAuditRecorder auditRecorder) {
        this.appRepository = appRepository;
        this.actorRepository = actorRepository;
        this.identityRepository = identityRepository;
        this.apiKeyRepository = apiKeyRepository;
        this.knowledgeBaseQueryUseCase = knowledgeBaseQueryUseCase;
        this.teamUseCase = teamUseCase;
        this.auditRecorder = auditRecorder;
    }

    // ==================== 请求体 ====================

    public static class AppRequest {
        private String systemId;
        private String systemName;
        private String description;
        private Long apiKeyId;
        private List<String> kbIds;
        private String jwtSecretRef;

        public String getSystemId() { return systemId; }
        public void setSystemId(String systemId) { this.systemId = systemId; }
        public String getSystemName() { return systemName; }
        public void setSystemName(String systemName) { this.systemName = systemName; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public Long getApiKeyId() { return apiKeyId; }
        public void setApiKeyId(Long apiKeyId) { this.apiKeyId = apiKeyId; }
        public List<String> getKbIds() { return kbIds; }
        public void setKbIds(List<String> kbIds) { this.kbIds = kbIds; }
        public String getJwtSecretRef() { return jwtSecretRef; }
        public void setJwtSecretRef(String jwtSecretRef) { this.jwtSecretRef = jwtSecretRef; }
    }

    public static class ActorRequest {
        private String actorType;
        private String actorId;
        private String displayName;
        private String delegationMode;
        private Long ownerUserId;
        private String status;

        public String getActorType() { return actorType; }
        public void setActorType(String actorType) { this.actorType = actorType; }
        public String getActorId() { return actorId; }
        public void setActorId(String actorId) { this.actorId = actorId; }
        public String getDisplayName() { return displayName; }
        public void setDisplayName(String displayName) { this.displayName = displayName; }
        public String getDelegationMode() { return delegationMode; }
        public void setDelegationMode(String delegationMode) { this.delegationMode = delegationMode; }
        public Long getOwnerUserId() { return ownerUserId; }
        public void setOwnerUserId(Long ownerUserId) { this.ownerUserId = ownerUserId; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
    }

    public static class IdentityRequest {
        private String externalUserId;
        private Long internalUserId;
        private String actorType;
        private String actorId;
        private String delegationMode;
        private List<String> scopes;
        private List<Long> allowedActorIds;
        private String status;

        public String getExternalUserId() { return externalUserId; }
        public void setExternalUserId(String externalUserId) { this.externalUserId = externalUserId; }
        public Long getInternalUserId() { return internalUserId; }
        public void setInternalUserId(Long internalUserId) { this.internalUserId = internalUserId; }
        public String getActorType() { return actorType; }
        public void setActorType(String actorType) { this.actorType = actorType; }
        public String getActorId() { return actorId; }
        public void setActorId(String actorId) { this.actorId = actorId; }
        public String getDelegationMode() { return delegationMode; }
        public void setDelegationMode(String delegationMode) { this.delegationMode = delegationMode; }
        public List<String> getScopes() { return scopes; }
        public void setScopes(List<String> scopes) { this.scopes = scopes; }
        public List<Long> getAllowedActorIds() { return allowedActorIds; }
        public void setAllowedActorIds(List<Long> allowedActorIds) { this.allowedActorIds = allowedActorIds; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
    }

    // ==================== 权限 / 作用域 ====================

    private boolean canManage() {
        return PermissionHelper.isTeamAdmin();
    }

    /** 平台 admin 未切团队时为 null（跨团队视图）；团队管理员为本团队。 */
    private Long scopeTeamId() {
        return PermissionHelper.isPlatformAdmin() ? null : PermissionHelper.getCurrentUserTeamId();
    }

    /** 泛型 fail，按返回上下文推断 T，便于各 ApiResponse<T> 方法复用。 */
    private static <T> ApiResponse<T> fail(String code, String msg, String traceId) {
        return ApiResponse.fail(code, msg, traceId);
    }

    /** 原始类型返回，便于复用于各种 ApiResponse<T> 方法（泛型不协变）。 */
    @SuppressWarnings("rawtypes")
    private ApiResponse forbidden() {
        return fail("403", "仅团队管理员可管理接入应用", TraceIdHolder.getOrCreate());
    }

    /** 取归属校验后的应用：平台 admin 可跨团队，团队管理员仅限本团队。 */
    private SysAppEntity ownedApp(Long id) {
        Long teamId = scopeTeamId();
        if (teamId == null && PermissionHelper.isPlatformAdmin()) {
            return appRepository.findById(id); // 平台 admin 跨团队
        }
        return appRepository.findByIdAndTeam(id, teamId);
    }

    // ==================== metadata ====================

    /** 下拉选项：可选 API Key / 知识库 / 内部用户 / actor 类型 / 委托模式 / 能力说明。 */
    @GetMapping("/metadata")
    public ApiResponse<Map<String, Object>> metadata() {
        if (!canManage()) {
            return forbidden();
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("apiKeys", listTeamKeys());
        data.put("knowledgeBases", listTeamKbs());
        data.put("users", listTeamUsers());
        data.put("actorTypes", actorTypeOptions());
        data.put("delegationModes", delegationModeOptions());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    // ==================== apps ====================

    /** 列出本团队应用（含状态、绑定 Key、actor 数）。 */
    @GetMapping
    public ApiResponse<List<Map<String, Object>>> list() {
        if (!canManage()) {
            return forbidden();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (SysAppEntity app : appRepository.findByTeam(scopeTeamId())) {
            Map<String, Object> m = appToMap(app);
            m.put("actorCount", actorRepository.findByApp(app.getId()).size());
            result.add(m);
        }
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /** 应用详情（含 actor 列表、身份映射列表）。 */
    @GetMapping("/{id}")
    public ApiResponse<Map<String, Object>> detail(@PathVariable Long id) {
        if (!canManage()) {
            return forbidden();
        }
        SysAppEntity app = ownedApp(id);
        if (app == null) {
            return fail("404", "应用不存在或无权访问", TraceIdHolder.getOrCreate());
        }
        Map<String, Object> data = appToMap(app);
        data.put("actors", actorRepository.findByApp(app.getId()).stream().map(this::actorToMap).toList());
        data.put("identities", identityRepository.findByApp(app.getId()).stream().map(this::identityToMap).toList());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    /** 创建应用（生成 clientId/clientSecret，明文仅返回一次）。 */
    @PostMapping
    public ApiResponse<Map<String, Object>> create(@RequestBody AppRequest req) {
        if (!canManage()) {
            return forbidden();
        }
        Long userId = PermissionHelper.getCurrentUserId();
        Long teamId = scopeTeamId();
        if (teamId == null) {
            return fail("400", "请先选择团队再创建应用", TraceIdHolder.getOrCreate());
        }
        if (req.getSystemId() == null || req.getSystemId().isBlank()
                || req.getSystemName() == null || req.getSystemName().isBlank()) {
            return fail("400", "systemId 与应用名称必填", TraceIdHolder.getOrCreate());
        }
        if (appRepository.findBySystemId(req.getSystemId().trim()) != null) {
            return fail("409", "systemId 已存在", TraceIdHolder.getOrCreate());
        }
        Long apiKeyId = req.getApiKeyId();
        if (apiKeyId != null) {
            ApiKeyEntity key = apiKeyRepository.findByIdAndTeam(apiKeyId, teamId);
            if (key == null) {
                return fail("400", "绑定的 API Key 不属于本团队", TraceIdHolder.getOrCreate());
            }
        }
        SysAppEntity app = appRepository.create(
                req.getSystemId().trim(), req.getSystemName().trim(), req.getDescription(),
                teamId, userId, apiKeyId, join(req.getKbIds()), req.getJwtSecretRef());
        auditRecorder.record("app", "create", app.getId(), teamId);

        Map<String, Object> data = appToMap(app);
        data.put("clientId", app.getClientId());
        data.put("clientSecret", app.getClientSecretRaw());
        data.put("hint", "clientSecret 明文仅展示一次，请立即保存；换取 token 用 clientId + clientSecret + externalUserId。");
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    /** 更新应用（名称、描述、KB 范围、绑定 Key、jwtSecretRef）。 */
    @PutMapping("/{id}")
    public ApiResponse<Map<String, Object>> update(@PathVariable Long id, @RequestBody AppRequest req) {
        if (!canManage()) {
            return forbidden();
        }
        SysAppEntity app = ownedApp(id);
        if (app == null) {
            return fail("404", "应用不存在或无权访问", TraceIdHolder.getOrCreate());
        }
        if (req.getSystemName() != null && !req.getSystemName().isBlank()) {
            app.setSystemName(req.getSystemName().trim());
        }
        app.setDescription(req.getDescription());
        app.setKbIds(join(req.getKbIds()));
        app.setJwtSecretRef(req.getJwtSecretRef());
        if (req.getApiKeyId() != null) {
            Long teamId = app.getTeamId();
            if (apiKeyRepository.findByIdAndTeam(req.getApiKeyId(), teamId) == null) {
                return fail("400", "绑定的 API Key 不属于本团队", TraceIdHolder.getOrCreate());
            }
            app.setApiKeyId(req.getApiKeyId());
        }
        appRepository.update(app);
        auditRecorder.record("app", "update", app.getId(), app.getTeamId());
        return ApiResponse.success(appToMap(app), TraceIdHolder.getOrCreate());
    }

    /** 停用应用（临时切断接入）。 */
    @PostMapping("/{id}/disable")
    public ApiResponse<Void> disable(@PathVariable Long id) {
        if (!canManage()) {
            return forbidden();
        }
        SysAppEntity app = ownedApp(id);
        if (app == null) {
            return fail("404", "应用不存在或无权访问", TraceIdHolder.getOrCreate());
        }
        appRepository.disable(id, app.getTeamId());
        auditRecorder.record("app", "disable", id, app.getTeamId());
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 删除应用（级联删除 actor 与映射）。 */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        if (!canManage()) {
            return forbidden();
        }
        SysAppEntity app = ownedApp(id);
        if (app == null) {
            return fail("404", "应用不存在或无权访问", TraceIdHolder.getOrCreate());
        }
        actorRepository.deleteByAppId(id);
        identityRepository.deleteByAppId(id);
        appRepository.deleteByIdAndTeam(id, app.getTeamId());
        auditRecorder.record("app", "delete", id, app.getTeamId());
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 轮换 clientSecret（明文仅返回一次）。 */
    @PostMapping("/{id}/rotate-secret")
    public ApiResponse<Map<String, Object>> rotateSecret(@PathVariable Long id) {
        if (!canManage()) {
            return forbidden();
        }
        SysAppEntity app = ownedApp(id);
        if (app == null) {
            return fail("404", "应用不存在或无权访问", TraceIdHolder.getOrCreate());
        }
        String raw = appRepository.rotateSecret(id, app.getTeamId());
        auditRecorder.record("app", "rotate_secret", id, app.getTeamId());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("clientSecret", raw);
        data.put("hint", "新 clientSecret 已生效，旧值立即失效。明文仅展示一次。");
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    // ==================== actors ====================

    @GetMapping("/{id}/actors")
    public ApiResponse<List<Map<String, Object>>> listActors(@PathVariable Long id) {
        if (!canManage()) {
            return forbidden();
        }
        SysAppEntity app = ownedApp(id);
        if (app == null) {
            return fail("404", "应用不存在或无权访问", TraceIdHolder.getOrCreate());
        }
        return ApiResponse.success(
                actorRepository.findByApp(id).stream().map(this::actorToMap).toList(),
                TraceIdHolder.getOrCreate());
    }

    @PostMapping("/{id}/actors")
    public ApiResponse<Map<String, Object>> createActor(@PathVariable Long id, @RequestBody ActorRequest req) {
        if (!canManage()) {
            return forbidden();
        }
        SysAppEntity app = ownedApp(id);
        if (app == null) {
            return fail("404", "应用不存在或无权访问", TraceIdHolder.getOrCreate());
        }
        if (req.getActorType() == null || req.getActorType().isBlank()) {
            return fail("400", "actor 类型必填", TraceIdHolder.getOrCreate());
        }
        if (!"human".equals(req.getActorType())
                && (req.getActorId() == null || req.getActorId().isBlank())) {
            return fail("400", "service / agent 类型必须提供 actorId", TraceIdHolder.getOrCreate());
        }
        SysAppActorEntity actor = new SysAppActorEntity();
        actor.setAppId(id);
        actor.setActorType(req.getActorType().trim());
        actor.setActorId(req.getActorId() == null ? null : req.getActorId().trim());
        actor.setDisplayName(req.getDisplayName());
        actor.setDelegationMode(req.getDelegationMode());
        actor.setOwnerUserId(req.getOwnerUserId());
        actor.setStatus(req.getStatus());
        try {
            actorRepository.insert(actor);
        } catch (Exception e) {
            return fail("409", "该 actor 已存在", TraceIdHolder.getOrCreate());
        }
        auditRecorder.record("app_actor", "create", actor.getId(), app.getTeamId());
        return ApiResponse.success(actorToMap(actor), TraceIdHolder.getOrCreate());
    }

    @PutMapping("/actors/{actorId}")
    public ApiResponse<Map<String, Object>> updateActor(@PathVariable Long actorId, @RequestBody ActorRequest req) {
        if (!canManage()) {
            return forbidden();
        }
        SysAppActorEntity actor = actorRepository.findById(actorId);
        if (actor == null) {
            return fail("404", "主体不存在", TraceIdHolder.getOrCreate());
        }
        SysAppEntity app = ownedApp(actor.getAppId());
        if (app == null) {
            return forbidden();
        }
        actor.setDisplayName(req.getDisplayName());
        actor.setDelegationMode(req.getDelegationMode());
        actor.setOwnerUserId(req.getOwnerUserId());
        if (req.getStatus() != null && !req.getStatus().isBlank()) {
            actor.setStatus(req.getStatus());
        }
        actorRepository.update(actor);
        auditRecorder.record("app_actor", "update", actorId, app.getTeamId());
        return ApiResponse.success(actorToMap(actor), TraceIdHolder.getOrCreate());
    }

    @DeleteMapping("/actors/{actorId}")
    public ApiResponse<Void> deleteActor(@PathVariable Long actorId) {
        if (!canManage()) {
            return forbidden();
        }
        SysAppActorEntity actor = actorRepository.findById(actorId);
        if (actor == null) {
            return fail("404", "主体不存在", TraceIdHolder.getOrCreate());
        }
        SysAppEntity app = ownedApp(actor.getAppId());
        if (app == null) {
            return forbidden();
        }
        actorRepository.deleteByIdAndApp(actorId, actor.getAppId());
        auditRecorder.record("app_actor", "delete", actorId, app.getTeamId());
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    // ==================== identities ====================

    @GetMapping("/{id}/identities")
    public ApiResponse<List<Map<String, Object>>> listIdentities(@PathVariable Long id) {
        if (!canManage()) {
            return forbidden();
        }
        SysAppEntity app = ownedApp(id);
        if (app == null) {
            return fail("404", "应用不存在或无权访问", TraceIdHolder.getOrCreate());
        }
        return ApiResponse.success(
                identityRepository.findByApp(id).stream().map(this::identityToMap).toList(),
                TraceIdHolder.getOrCreate());
    }

    @PostMapping("/{id}/identities")
    public ApiResponse<Map<String, Object>> createIdentity(@PathVariable Long id, @RequestBody IdentityRequest req) {
        if (!canManage()) {
            return forbidden();
        }
        SysAppEntity app = ownedApp(id);
        if (app == null) {
            return fail("404", "应用不存在或无权访问", TraceIdHolder.getOrCreate());
        }
        if (req.getExternalUserId() == null || req.getExternalUserId().isBlank()
                || req.getInternalUserId() == null) {
            return fail("400", "外部用户 ID 与内部用户必填", TraceIdHolder.getOrCreate());
        }
        SysAppIdentityEntity identity = new SysAppIdentityEntity();
        identity.setAppId(id);
        identity.setExternalUserId(req.getExternalUserId().trim());
        identity.setInternalUserId(req.getInternalUserId());
        identity.setActorType(req.getActorType());
        identity.setActorId(req.getActorId());
        identity.setDelegationMode(req.getDelegationMode());
        identity.setScopes(join(req.getScopes()));
        identity.setAllowedActorIds(joinIds(req.getAllowedActorIds()));
        identity.setStatus(req.getStatus());
        try {
            identityRepository.insert(identity);
        } catch (Exception e) {
            return fail("409", "该外部用户映射已存在", TraceIdHolder.getOrCreate());
        }
        auditRecorder.record("app_identity", "create", identity.getId(), app.getTeamId());
        return ApiResponse.success(identityToMap(identity), TraceIdHolder.getOrCreate());
    }

    @PutMapping("/identities/{mappingId}")
    public ApiResponse<Map<String, Object>> updateIdentity(@PathVariable Long mappingId,
                                                           @RequestBody IdentityRequest req) {
        if (!canManage()) {
            return forbidden();
        }
        SysAppIdentityEntity identity = identityRepository.findById(mappingId);
        if (identity == null) {
            return fail("404", "映射不存在", TraceIdHolder.getOrCreate());
        }
        SysAppEntity app = ownedApp(identity.getAppId());
        if (app == null) {
            return forbidden();
        }
        if (req.getInternalUserId() != null) {
            identity.setInternalUserId(req.getInternalUserId());
        }
        identity.setActorType(req.getActorType());
        identity.setActorId(req.getActorId());
        identity.setDelegationMode(req.getDelegationMode());
        identity.setScopes(join(req.getScopes()));
        identity.setAllowedActorIds(joinIds(req.getAllowedActorIds()));
        if (req.getStatus() != null && !req.getStatus().isBlank()) {
            identity.setStatus(req.getStatus());
        }
        identityRepository.update(identity);
        auditRecorder.record("app_identity", "update", mappingId, app.getTeamId());
        return ApiResponse.success(identityToMap(identity), TraceIdHolder.getOrCreate());
    }

    @DeleteMapping("/identities/{mappingId}")
    public ApiResponse<Void> deleteIdentity(@PathVariable Long mappingId) {
        if (!canManage()) {
            return forbidden();
        }
        SysAppIdentityEntity identity = identityRepository.findById(mappingId);
        if (identity == null) {
            return fail("404", "映射不存在", TraceIdHolder.getOrCreate());
        }
        SysAppEntity app = ownedApp(identity.getAppId());
        if (app == null) {
            return forbidden();
        }
        identityRepository.deleteByIdAndApp(mappingId, identity.getAppId());
        auditRecorder.record("app_identity", "delete", mappingId, app.getTeamId());
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    // ==================== 内部辅助 ====================

    private Map<String, Object> appToMap(SysAppEntity app) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", app.getId());
        m.put("teamId", app.getTeamId());
        m.put("systemId", app.getSystemId());
        m.put("systemName", app.getSystemName());
        m.put("description", app.getDescription());
        m.put("status", app.getStatus());
        m.put("clientId", app.getClientId());
        m.put("apiKeyId", app.getApiKeyId());
        m.put("kbIds", splitToList(app.getKbIds()));
        m.put("jwtSecretRef", app.getJwtSecretRef());
        m.put("createdAt", app.getCreatedAt());
        m.put("updatedAt", app.getUpdatedAt());
        return m;
    }

    private Map<String, Object> actorToMap(SysAppActorEntity actor) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", actor.getId());
        m.put("appId", actor.getAppId());
        m.put("actorType", actor.getActorType());
        m.put("actorId", actor.getActorId());
        m.put("displayName", actor.getDisplayName());
        m.put("delegationMode", actor.getDelegationMode());
        m.put("ownerUserId", actor.getOwnerUserId());
        m.put("status", actor.getStatus());
        m.put("createdAt", actor.getCreatedAt());
        return m;
    }

    private Map<String, Object> identityToMap(SysAppIdentityEntity identity) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", identity.getId());
        m.put("appId", identity.getAppId());
        m.put("externalUserId", identity.getExternalUserId());
        m.put("internalUserId", identity.getInternalUserId());
        m.put("actorType", identity.getActorType());
        m.put("actorId", identity.getActorId());
        m.put("delegationMode", identity.getDelegationMode());
        m.put("scopes", splitToList(identity.getScopes()));
        m.put("allowedActorIds", identity.getAllowedActorIds() == null
                ? List.of() : splitToList(identity.getAllowedActorIds()).stream().map(Long::valueOf).toList());
        m.put("status", identity.getStatus());
        m.put("createdAt", identity.getCreatedAt());
        return m;
    }

    private List<Map<String, Object>> listTeamKeys() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ApiKeyEntity key : apiKeyRepository.findByTeam(scopeTeamId())) {
            if (!"active".equals(key.getStatus())) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", key.getId());
            m.put("name", key.getName());
            m.put("prefix", key.getPrefix());
            out.add(m);
        }
        return out;
    }

    private List<Map<String, Object>> listTeamKbs() {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            PageVO<KnowledgeBaseSummaryVO> page = knowledgeBaseQueryUseCase.listPage(
                    scopeTeamId(), null, "active", null, 1, 500);
            for (KnowledgeBaseSummaryVO kb : page.getList()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", String.valueOf(kb.getId()));
                m.put("name", kb.getKbName());
                m.put("code", kb.getKbCode());
                out.add(m);
            }
        } catch (Exception e) {
            LOGGER.warn("【接入应用】加载可选知识库失败", e);
        }
        return out;
    }

    private List<Map<String, Object>> listTeamUsers() {
        List<Map<String, Object>> out = new ArrayList<>();
        Long teamId = scopeTeamId();
        if (teamId == null) {
            return out; // 平台 admin 跨团队，需先切团队才能选内部用户
        }
        try {
            for (TeamMemberVO member : teamUseCase.listMembers(teamId)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", member.getUserId());
                m.put("displayName", member.getDisplayName());
                m.put("userName", member.getUserName());
                out.add(m);
            }
        } catch (Exception e) {
            LOGGER.warn("【接入应用】加载可选成员失败", e);
        }
        return out;
    }

    private List<Map<String, Object>> actorTypeOptions() {
        return List.of(
                option("human", "真人", "真人直接调用，数据权限归属该用户本人。"),
                option("service", "服务账号", "系统 / 服务账号自主调用，actorId 为系统标识。"),
                option("agent", "数字员工", "数字员工调用，可设委托模式，由平台权威声明、调用方无法伪造。"));
    }

    private List<Map<String, Object>> delegationModeOptions() {
        return List.of(
                option("direct", "直连", "真人直接调用，数据权限归属本人。"),
                option("delegated", "委托", "真人委托给数字员工，数据权限仍按委托人计算。"),
                option("autonomous", "自主", "数字员工自主调用，无真人 subject；数据权限归属该 actor 上显式配置的服务账号，不受 Key 创建人变动影响。"));
    }

    private Map<String, Object> option(String code, String label, String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("label", label);
        m.put("description", description);
        return m;
    }

    private static String join(List<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        return String.join(",", values.stream().filter(s -> s != null && !s.isBlank()).toList());
    }

    private static String joinIds(List<Long> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        return String.join(",", values.stream().map(String::valueOf).toList());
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
