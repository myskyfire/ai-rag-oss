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
import org.springframework.web.bind.annotation.PostMapping;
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

    /** 全量重建：field 注入避免改动构造签名。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.airag.application.ops.ReindexAllUseCase reindexAllUseCase;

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
     * 查询配额策略默认值（能力 2）。
     *
     * <p>返回开关状态、默认超限动作，以及四个维度的上限。用于运维确认「当前生效的配额口径」。</p>
     */
    @GetMapping("/quota-policy")
    public ApiResponse<Map<String, Object>> quotaPolicy() {
        LOGGER.info("【系统】获取配额策略");
        return ApiResponse.success(quotaUseCase.describePolicy(), TraceIdHolder.getOrCreate());
    }

    /**
     * 查询配额实时用量（能力 2）。
     *
     * <p>超限报错时用户会问「我的用量到底多少」，这个接口给出可解释的答案。
     * 单个维度统计失败时该维度 {@code current} 为 {@code null}，不影响其它维度。</p>
     *
     * @param kbId   知识库 ID，为空则跳过 KB 维度
     * @param teamId 团队 ID，为空则跳过团队维度
     */
    @GetMapping("/quota-usage")
    public ApiResponse<Map<String, Object>> quotaUsage(
            @RequestParam(value = "kbId", required = false) Long kbId,
            @RequestParam(value = "teamId", required = false) Long teamId) {
        LOGGER.info("【系统】获取配额用量 | kbId={} | teamId={}", kbId, teamId);
        return ApiResponse.success(quotaUseCase.describeUsage(kbId, teamId), TraceIdHolder.getOrCreate());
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
        if (!com.airag.framework.auth.service.PermissionHelper.isAdmin()) {
            throw new com.airag.common.exception.BizException(
                com.airag.common.constant.ErrorCodes.FORBIDDEN, "仅管理员可修改动态配置");
        }
        if (dynamicConfigService == null) {
            throw new com.airag.common.exception.BizException(
                com.airag.common.constant.ErrorCodes.SERVICE_UNAVAILABLE, "配置热更新服务不可用");
        }
        dynamicConfigService.set(key, value);
        LOGGER.info("【系统】动态配置已更新并广播 | key={} | admin={}", key,
            com.airag.framework.auth.service.PermissionHelper.getCurrentUserId());
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }
}
