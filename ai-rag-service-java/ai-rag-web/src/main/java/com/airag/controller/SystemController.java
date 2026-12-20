package com.airag.controller;

import com.airag.application.quota.QuotaUseCase;
import com.airag.application.retention.RetentionUseCase;
import com.airag.application.search.SearchQualityUseCase;
import com.airag.application.system.DynamicConfigService;
import com.airag.application.system.SystemUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.preset.PresetRegistry;
import com.airag.domain.retention.RetentionProperties;
import com.airag.domain.retention.RetentionRunResult;
import com.airag.domain.search.vo.SearchQualityVO;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 系统级接口：模型注册表、预设模版、搜索统计、检索质量指标。
 */
@RestController
@RequestMapping("/rag/system")
public class SystemController {

    private static final Logger LOGGER = LoggerFactory.getLogger(SystemController.class);

    private final SystemUseCase systemUseCase;
    private final PresetRegistry presetRegistry;
    private final SearchQualityUseCase searchQualityUseCase;
    private final QuotaUseCase quotaUseCase;
    private final RetentionUseCase retentionUseCase;

    /** 配置热更新（P2-10）：field 注入避免改动构造签名。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DynamicConfigService dynamicConfigService;

    /** 问答能力开关（多模态）：field 注入避免改动构造签名。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.airag.application.search.MultimodalImageSupport multimodalImageSupport;

    /** 全量重建：field 注入避免改动构造签名。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.airag.application.ops.ReindexAllUseCase reindexAllUseCase;

    /** 团队级 S3 存储后端：field 注入避免改动构造签名。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.airag.application.storage.TeamStorageBackendService teamStorageBackendService;

    /** 团队额度扩容申请：field 注入避免改动构造签名。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.airag.application.quota.TeamQuotaRequestUseCase teamQuotaRequestUseCase;

    /** 可动态配置项目录（页面可视化修改）：field 注入避免改动构造签名。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.airag.application.system.DynamicConfigCatalogService dynamicConfigCatalogService;

    public SystemController(SystemUseCase systemUseCase,
                            PresetRegistry presetRegistry,
                            SearchQualityUseCase searchQualityUseCase,
                            QuotaUseCase quotaUseCase,
                            RetentionUseCase retentionUseCase) {
        this.systemUseCase = systemUseCase;
        this.presetRegistry = presetRegistry;
        this.searchQualityUseCase = searchQualityUseCase;
        this.quotaUseCase = quotaUseCase;
        this.retentionUseCase = retentionUseCase;
    }

    /** 平台管理员概览统计卡片：用户/团队/模型/审计 四项计数。 */
    @GetMapping("/platform-stats")
    public ApiResponse<Map<String, Object>> platformStats() {
        if (!com.airag.framework.auth.service.PermissionHelper.isTeamAdmin()) {
            throw new com.airag.common.exception.BizException(
                    com.airag.common.constant.ErrorCodes.FORBIDDEN, "仅管理员可查看平台统计");
        }
        LOGGER.info("【系统】获取平台概览统计");
        return ApiResponse.success(systemUseCase.getPlatformStats(), TraceIdHolder.getOrCreate());
    }

    @GetMapping("/models")
    public ApiResponse<?> getModelRegistry() {
        LOGGER.info("【系统】获取模型注册表");
        return ApiResponse.success(systemUseCase.getModelRegistry(), TraceIdHolder.getOrCreate());
    }

    @GetMapping("/presets")
    public ApiResponse<List<Map<String, Object>>> getPresets() {
        LOGGER.info("【系统】获取预设模板列表");
        List<Map<String, Object>> presets = presetRegistry.buildPresets();
        LOGGER.info("【系统】预设模板列表获取完成 | presetCount={}", presets.size());
        return ApiResponse.success(presets, TraceIdHolder.getOrCreate());
    }

    @GetMapping("/search-stats")
    public ApiResponse<Map<String, Object>> searchStats() {
        LOGGER.info("【系统】获取搜索统计");
        return ApiResponse.success(systemUseCase.getSearchStats(), TraceIdHolder.getOrCreate());
    }

    /**
     * 检索质量指标：回答"检索是不是变差了"。
     *
     * @param from 起始日期 yyyy-MM-dd，默认 7 天前
     * @param to   截止日期 yyyy-MM-dd，默认今天
     * @param kbId 知识库 ID，为空表示全部
     */
    @GetMapping("/search-quality")
    public ApiResponse<SearchQualityVO> searchQuality(
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "kbId", required = false) Long kbId) {
        requirePlatformAdmin();
        LOGGER.info("【系统】获取检索质量指标 | from={} | to={} | kbId={}", from, to, kbId);
        return ApiResponse.success(
                searchQualityUseCase.getQuality(from, to, kbId), TraceIdHolder.getOrCreate());
    }

    @GetMapping("/graph-config-presets")
    public ApiResponse<List<Map<String, Object>>> getGraphConfigPresets() {
        LOGGER.info("【系统】获取图谱配置预设模板列表");
        List<Map<String, Object>> presets = presetRegistry.buildGraphConfigPresets();
        LOGGER.info("【系统】图谱配置预设模板列表获取完成 | presetCount={}", presets.size());
        return ApiResponse.success(presets, TraceIdHolder.getOrCreate());
    }

    /**
     * 平台管理员：列出所有团队的存储额度与已用。
     *
     * <p>中台为团队提供存储但不无限买单——默认 10GB 由中台承担，超额需团队自费。
     * 管理员在此查看各团队「额度 / 已用」，并为超额团队调整额度（付费扩容入口）。</p>
     */
    @GetMapping("/team-storage-quotas")
    public ApiResponse<Map<String, Object>> teamStorageQuotas() {
        requirePlatformAdmin();
        LOGGER.info("【系统】获取团队存储额度列表");
        return ApiResponse.success(quotaUseCase.listTeamQuotas(), TraceIdHolder.getOrCreate());
    }

    /** 平台管理员：列出所有配置了独立 S3 后端的团队（脱敏，不含 AK/SK）。 */
    @GetMapping("/team-storage-backends")
    public ApiResponse<Object> teamStorageBackends() {
        requirePlatformAdmin();
        LOGGER.info("【系统】获取团队存储后端列表");
        return ApiResponse.success(teamStorageBackendService == null
            ? java.util.List.of() : teamStorageBackendService.listAll(), TraceIdHolder.getOrCreate());
    }

    /**
     * 平台管理员：调整某团队存储额度（付费扩容入口）。仅平台管理员。
     *
     * <p>落库后上传链路下次读取即生效。写入审计日志由 {@code AuditTrailInterceptor} 统一处理。</p>
     */
    @PutMapping("/team-storage-quota")
    public ApiResponse<Map<String, Object>> updateTeamStorageQuota(@RequestBody Map<String, Object> body) {
        requirePlatformAdmin();
        Long adminId = com.airag.framework.auth.service.PermissionHelper.getCurrentUserId();
        if (adminId != null) {
            body.put("updatedBy", adminId);
        }
        LOGGER.info("【系统】更新团队存储额度 | admin={}", adminId);
        return ApiResponse.success(quotaUseCase.updateTeamQuota(body), TraceIdHolder.getOrCreate());
    }

    /**
     * 查询团队存储额度与已用（团队成员看自己）。
     *
     * <p>返回「限额多少 G / 已用多少 G」两个核心数字。统计失败时 usedBytes 为 null，
     * 不影响额度展示。</p>
     *
     * @param teamId 团队 ID，来自登录会话；为空时不查询
     */
    @GetMapping("/quota-usage")
    public ApiResponse<Map<String, Object>> quotaUsage(
            @RequestParam(value = "teamId", required = false) Long teamId) {
        LOGGER.info("【系统】获取团队存储用量 | teamId={}", teamId);
        return ApiResponse.success(quotaUseCase.describeMyUsage(teamId), TraceIdHolder.getOrCreate());
    }

    // ==================== 团队存储额度扩容申请（轻量留痕，非审批流） ====================

    /** 团队成员：提交扩容申请（当前会话团队，不可越权）。 */
    @PostMapping("/quota-request")
    public ApiResponse<Map<String, Object>> submitQuotaRequest(@RequestBody Map<String, Object> body) {
        requireQuotaRequestService();
        LOGGER.info("【配额申请】收到团队扩容申请");
        return ApiResponse.success(teamQuotaRequestUseCase.submit(body), TraceIdHolder.getOrCreate());
    }

    /** 团队成员：查看自己团队的申请历史。 */
    @GetMapping("/quota-request/my")
    public ApiResponse<Map<String, Object>> myQuotaRequests(
            @RequestParam(value = "teamId", required = false) Long teamId) {
        requireQuotaRequestService();
        return ApiResponse.success(teamQuotaRequestUseCase.myRequests(teamId), TraceIdHolder.getOrCreate());
    }

    /** 平台管理员：扩容申请列表（status 为空查全部，否则按 PENDING/APPROVED/REJECTED 过滤）。 */
    @GetMapping("/quota-requests")
    public ApiResponse<Map<String, Object>> quotaRequests(
            @RequestParam(value = "status", required = false) String status) {
        requirePlatformAdmin();
        requireQuotaRequestService();
        return ApiResponse.success(teamQuotaRequestUseCase.listRequests(status), TraceIdHolder.getOrCreate());
    }

    /** 平台管理员：批准扩容申请（直接改额度，即时生效；可用 grantedBytes 覆盖）。 */
    @PostMapping("/quota-request/{id}/approve")
    public ApiResponse<Map<String, Object>> approveQuotaRequest(
            @PathVariable("id") Long id, @RequestBody(required = false) Map<String, Object> body) {
        requirePlatformAdmin();
        requireQuotaRequestService();
        Long adminId = com.airag.framework.auth.service.PermissionHelper.getCurrentUserId();
        Map<String, Object> payload = body == null ? new java.util.HashMap<>() : body;
        if (adminId != null) {
            payload.put("decidedBy", adminId);
        }
        LOGGER.info("【配额申请】批准申请 | id={} | admin={}", id, adminId);
        return ApiResponse.success(teamQuotaRequestUseCase.approve(id, payload), TraceIdHolder.getOrCreate());
    }

    /** 平台管理员：驳回扩容申请（记原因，不改额度）。 */
    @PostMapping("/quota-request/{id}/reject")
    public ApiResponse<Map<String, Object>> rejectQuotaRequest(
            @PathVariable("id") Long id, @RequestBody(required = false) Map<String, Object> body) {
        requirePlatformAdmin();
        requireQuotaRequestService();
        Long adminId = com.airag.framework.auth.service.PermissionHelper.getCurrentUserId();
        Map<String, Object> payload = body == null ? new java.util.HashMap<>() : body;
        if (adminId != null) {
            payload.put("decidedBy", adminId);
        }
        LOGGER.info("【配额申请】驳回申请 | id={} | admin={}", id, adminId);
        return ApiResponse.success(teamQuotaRequestUseCase.reject(id, payload), TraceIdHolder.getOrCreate());
    }

    private void requireQuotaRequestService() {
        if (teamQuotaRequestUseCase == null) {
            throw new com.airag.common.exception.BizException(
                    com.airag.common.constant.ErrorCodes.SERVICE_UNAVAILABLE, "扩容申请服务不可用");
        }
    }

    /**
     * 全量重建索引（运维接口，以 MySQL 为权威源）。
     *
     * <p>必须 confirm=true 才执行；分批游标扫描，maxItems 硬上限 2000；
     * 每条走既有单条 reindex 链路（异步任务，MQ/HTTP 通道自动跟随）。
     * 用于向量库/全文索引数据漂移后的全量恢复，配合 deploy/backup 与一致性巡检。</p>
     *
     * @param confirm      安全闸：true 才执行
     * @param kbId         可选：限定知识库
     * @param reviewStatus 可选：限定审批态（如 published）
     * @param lastId       游标，0 从头
     * @param maxItems     本批最大条数（默认 500）
     */
    @PostMapping("/reindex-all")
    public ApiResponse<Map<String, Object>> reindexAll(
            @RequestParam(value = "confirm", defaultValue = "false") boolean confirm,
            @RequestParam(value = "kbId", required = false) Long kbId,
            @RequestParam(value = "reviewStatus", required = false) String reviewStatus,
            @RequestParam(value = "lastId", defaultValue = "0") long lastId,
            @RequestParam(value = "maxItems", defaultValue = "500") int maxItems) {
        requirePlatformAdmin();
        LOGGER.info("【系统】全量重建请求 | confirm={} | kbId={} | lastId={} | maxItems={}",
                confirm, kbId, lastId, maxItems);
        if (reindexAllUseCase == null) {
            return ApiResponse.fail("5001", "全量重建能力不可用", TraceIdHolder.getOrCreate());
        }
        return ApiResponse.success(
                reindexAllUseCase.reindexAll(confirm, kbId, reviewStatus, lastId, maxItems),
                TraceIdHolder.getOrCreate());
    }

    /**
     * 查询保留期与归档策略（能力 3）。
     *
     * <p>返回三个独立开关（总开关 / 归档 / 清理）与阈值参数，用于运维确认
     * 「当前到底会不会动数据」。</p>
     */
    @GetMapping("/retention-policy")
    public ApiResponse<java.util.Map<String, Object>> retentionPolicy() {
        requirePlatformAdmin();
        LOGGER.info("【系统】获取保留期策略");
        RetentionProperties policy = retentionUseCase.describePolicy();
        return ApiResponse.success(policy.describeAll(), TraceIdHolder.getOrCreate());
    }

    /**
     * 手动触发一轮保留期策略（能力 3）。
     *
     * <p>灰度期间用来立刻验证策略效果，不必等到凌晨 03:30。仍然受三个开关约束：
     * 总开关关闭时什么都不做。</p>
     */
    @PostMapping("/retention-run")
    public ApiResponse<java.util.Map<String, Object>> retentionRun() {
        requirePlatformAdmin();
        LOGGER.info("【系统】手动触发保留期策略");
        RetentionRunResult result = retentionUseCase.runOnce();
        LOGGER.info("【系统】保留期策略执行完成 | {}", result);
        return ApiResponse.success(result.describe(), TraceIdHolder.getOrCreate());
    }

    /**
     * 配置热更新（P2-10）：查看当前动态配置快照。
     */
    @GetMapping("/dynamic-config")
    public ApiResponse<Object> dynamicConfig() {
        if (dynamicConfigService == null) {
            return ApiResponse.success(java.util.Map.of("enabled", false, "values", java.util.Map.of()),
                    TraceIdHolder.getOrCreate());
        }
        java.util.Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("enabled", dynamicConfigService.isEnabled());
        data.put("values", dynamicConfigService.snapshot());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    /**
     * 配置热更新（P2-10）：更新一个动态配置并广播到所有实例。仅管理员。
     */
    @PostMapping("/dynamic-config")
    public ApiResponse<Void> setDynamicConfig(@RequestParam String key, @RequestParam String value) {
        requirePlatformAdmin();
        if (dynamicConfigService == null) {
            throw new com.airag.common.exception.BizException(
                com.airag.common.constant.ErrorCodes.SERVICE_UNAVAILABLE, "配置热更新服务不可用");
        }
        dynamicConfigService.set(key, value);
        LOGGER.info("【系统】动态配置已更新并广播 | key={} | admin={}", key,
            com.airag.framework.auth.service.PermissionHelper.getCurrentUserId());
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /**
     * 可动态配置项目录：列出系统里"页面可改、改完即时生效"的所有配置项及其元数据。
     * 仅平台管理员可见。
     */
    @GetMapping("/config-items")
    public ApiResponse<Object> configItems() {
        requirePlatformAdmin();
        if (dynamicConfigCatalogService == null) {
            return ApiResponse.success(java.util.Map.of("items", java.util.List.of()),
                    TraceIdHolder.getOrCreate());
        }
        return ApiResponse.success(java.util.Map.of("items", dynamicConfigCatalogService.list()),
                TraceIdHolder.getOrCreate());
    }

    /**
     * 修改一个可动态配置项：按注册表白名单 + 类型 + 范围校验后写入并广播，即时生效。
     * 仅平台管理员可改。
     */
    @PutMapping("/config-items")
    public ApiResponse<Object> setConfigItem(@RequestParam String key, @RequestParam String value) {
        requirePlatformAdmin();
        if (dynamicConfigCatalogService == null) {
            throw new com.airag.common.exception.BizException(
                com.airag.common.constant.ErrorCodes.SERVICE_UNAVAILABLE, "配置目录服务不可用");
        }
        String normalized = dynamicConfigCatalogService.set(key, value);
        LOGGER.info("【系统】动态配置项已更新 | key={} | value={} | admin={}", key, normalized,
            com.airag.framework.auth.service.PermissionHelper.getCurrentUserId());
        return ApiResponse.success(java.util.Map.of("key", key, "value", normalized),
                TraceIdHolder.getOrCreate());
    }

    /**
     * 问答能力开关：查看多模态问答当前的生效值与配置文件默认值。
     * 页面开关与热更新总闸解耦，开箱即用；未覆盖时展示配置文件默认。
     */
    @GetMapping("/qa-settings")
    public ApiResponse<Object> qaSettings() {
        java.util.Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("available", multimodalImageSupport != null);
        if (multimodalImageSupport != null) {
            data.put("switches", multimodalImageSupport.describeSwitches());
        } else {
            data.put("switches", java.util.Map.of());
        }
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    /**
     * 问答能力开关：设置一个多模态开关（仅管理员）。白名单只允许已知 key。
     */
    @PostMapping("/qa-settings")
    public ApiResponse<Void> setQaSetting(@RequestParam String key, @RequestParam String value) {
        if (!com.airag.framework.auth.service.PermissionHelper.isTeamAdmin()) {
            throw new com.airag.common.exception.BizException(
                com.airag.common.constant.ErrorCodes.FORBIDDEN, "仅管理员可修改问答能力开关");
        }
        if (dynamicConfigService == null || multimodalImageSupport == null) {
            throw new com.airag.common.exception.BizException(
                com.airag.common.constant.ErrorCodes.SERVICE_UNAVAILABLE, "问答能力开关服务不可用");
        }
        java.util.Set<String> allowed = java.util.Set.of(
            com.airag.application.search.MultimodalImageSupport.SWITCH_ENABLED,
            com.airag.application.search.MultimodalImageSupport.SWITCH_MAX_IMAGES,
            com.airag.application.search.MultimodalImageSupport.SWITCH_MAX_BYTES);
        if (!allowed.contains(key)) {
            throw new com.airag.common.exception.BizException(
                com.airag.common.constant.ErrorCodes.BAD_REQUEST, "不支持的开关 key: " + key);
        }
        dynamicConfigService.setSwitch(key, value);
        LOGGER.info("【系统】问答能力开关已更新 | key={} | value={} | admin={}", key, value,
            com.airag.framework.auth.service.PermissionHelper.getCurrentUserId());
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /**
     * 平台级运维接口统一门禁：仅平台管理员可调用，团队 owner/admin 不可。
     * 用于检索质量、全量重建、保留期、配额策略等跨团队全局运维接口。
     */
    private void requirePlatformAdmin() {
        if (!com.airag.framework.auth.service.PermissionHelper.isPlatformAdmin()) {
            throw new com.airag.common.exception.BizException(
                com.airag.common.constant.ErrorCodes.FORBIDDEN, "仅平台管理员可执行该运维操作");
        }
    }
}
