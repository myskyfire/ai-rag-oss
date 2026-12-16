package com.airag.application.quota;

import com.airag.domain.quota.QuotaProperties;
import com.airag.domain.quota.QuotaService;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 配额查询用例。
 *
 * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 2「改动点」——
 * 需要能查到「当前用量/上限」，否则超限错误对运维不可解释。</p>
 */
@Service
public class QuotaUseCase {

    private final QuotaService quotaService;
    private final QuotaProperties quotaProperties;

    public QuotaUseCase(QuotaService quotaService, QuotaProperties quotaProperties) {
        this.quotaService = quotaService;
        this.quotaProperties = quotaProperties;
    }

    /**
     * 查询策略默认值（全局维度上限与开关状态）。
     *
     * @return 策略视图
     */
    public Map<String, Object> describePolicy() {
        return quotaProperties.describeAll();
    }

    /**
     * 查询某知识库/团队的实时用量。
     *
     * <p>只读聚合。单个维度统计失败时该维度 {@code current} 为 {@code null}，
     * 不影响其它维度——配额查询挂了不能连累上传主链路。</p>
     *
     * @param kbId   知识库 ID（可为空）
     * @param teamId 团队 ID（可为空）
     * @return 视图
     */
    public Map<String, Object> describeUsage(Long kbId, Long teamId) {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("kbId", kbId);
        result.put("teamId", teamId);
        result.put("usage", quotaService.describeUsage(kbId, teamId));
        return result;
    }
}
