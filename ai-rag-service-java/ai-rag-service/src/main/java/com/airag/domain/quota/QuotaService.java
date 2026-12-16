package com.airag.domain.quota;

import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 配额检查服务。
 *
 * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 2。</p>
 *
 * <h3>三条硬性约束（方案原文）</h3>
 * <ol>
 *   <li><b>配额检查必须在写对象存储之前</b>——否则超限时对象已落 MinIO，产生孤儿文件。</li>
 *   <li><b>默认关闭</b>——{@code rag.quota.enabled=false} 时直接放行，链路不变。</li>
 *   <li><b>失败不影响主链路</b>——统计异常时放行（fail-open），配额是治理手段不是可用性依赖。</li>
 * </ol>
 *
 * <h3>为什么统计失败要放行而不是拒绝</h3>
 * <p>配额检查是「锦上添花」的治理能力，不是安全边界。DB 抖动时如果因为查不出用量
 * 就拒绝上传，等于把治理能力变成了故障放大器。这与能力 1 缓存的方向一致：
 * <b>能力本身出问题，降级到「没有这个能力」，而不是降级到「功能不可用」。</b></p>
 */
@Service
public class QuotaService {

    private static final Logger LOGGER = LoggerFactory.getLogger(QuotaService.class);

    private final QuotaProperties properties;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final KnowledgeItemRepository knowledgeItemRepository;

    public QuotaService(QuotaProperties properties,
                        KnowledgeBaseRepository knowledgeBaseRepository,
                        KnowledgeItemRepository knowledgeItemRepository) {
        this.properties = properties;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.knowledgeItemRepository = knowledgeItemRepository;
    }

    /**
     * 上传文档前的配额检查。
     *
     * <p>覆盖四个维度：团队 KB 数（仅新建 KB 时）、单 KB 文档数、单 KB 存储字节、团队日上传量。</p>
     *
     * @param kbId       目标知识库 ID
     * @param teamId     团队 ID（可为空，为空则跳过团队维度）
     * @param fileBytes  本次文件字节数
     * @return 检查结果；{@link QuotaCheckResult#isAllowed()} 为 false 时调用方应拒绝请求
     */
    public QuotaCheckResult checkUpload(Long kbId, Long teamId, long fileBytes) {
        if (!properties.isEnabled()) {
            return QuotaCheckResult.allow();
        }
        Map<String, Object> violations = new LinkedHashMap<String, Object>();
        boolean blocked = false;
        try {
            // 维度 1：单 KB 文档数
            QuotaPolicy itemPolicy = policyOf(QuotaDimension.KB_ITEM_COUNT);
            if (itemPolicy.isEnabled()) {
                long count = knowledgeItemRepository.countByKbId(kbId);
                if (itemPolicy.isExceeded(count, 1)) {
                    violations.put(QuotaDimension.KB_ITEM_COUNT.name(), itemPolicy.describe(count, 1));
                    blocked |= itemPolicy.getMode() == QuotaPolicy.Mode.ENFORCE;
                    warnIfSoft(QuotaDimension.KB_ITEM_COUNT, itemPolicy, count, 1);
                }
            }

            // 维度 2：单 KB 存储字节
            QuotaPolicy storagePolicy = policyOf(QuotaDimension.KB_STORAGE_BYTES);
            if (storagePolicy.isEnabled()) {
                long used = knowledgeItemRepository.sumStorageBytesByKbId(kbId);
                if (storagePolicy.isExceeded(used, fileBytes)) {
                    violations.put(QuotaDimension.KB_STORAGE_BYTES.name(), storagePolicy.describe(used, fileBytes));
                    blocked |= storagePolicy.getMode() == QuotaPolicy.Mode.ENFORCE;
                    warnIfSoft(QuotaDimension.KB_STORAGE_BYTES, storagePolicy, used, fileBytes);
                }
            }

            // 维度 3：团队日上传量
            QuotaPolicy dailyPolicy = policyOf(QuotaDimension.TEAM_DAILY_UPLOAD_COUNT);
            if (dailyPolicy.isEnabled() && teamId != null) {
                List<Long> teamKbIds = knowledgeBaseRepository.findIdsByTeamId(teamId);
                LocalDateTime dayStart = LocalDate.now().atStartOfDay();
                long todayCount = knowledgeItemRepository.countTodayUploadsByTeam(teamId, teamKbIds, dayStart);
                if (dailyPolicy.isExceeded(todayCount, 1)) {
                    violations.put(QuotaDimension.TEAM_DAILY_UPLOAD_COUNT.name(),
                            dailyPolicy.describe(todayCount, 1));
                    blocked |= dailyPolicy.getMode() == QuotaPolicy.Mode.ENFORCE;
                    warnIfSoft(QuotaDimension.TEAM_DAILY_UPLOAD_COUNT, dailyPolicy, todayCount, 1);
                }
            }
        } catch (Exception e) {
            // 方案硬性约束：配额检查失败不影响主链路
            LOGGER.warn("【配额】检查异常，放行本次上传 | kbId={} | teamId={}", kbId, teamId, e);
            return QuotaCheckResult.allow();
        }

        if (violations.isEmpty()) {
            return QuotaCheckResult.allow();
        }
        return QuotaCheckResult.of(!blocked, violations);
    }

    /**
     * 新建知识库前的配额检查（团队 KB 数）。
     *
     * @param teamId 团队 ID
     * @return 检查结果
     */
    public QuotaCheckResult checkCreateKnowledgeBase(Long teamId) {
        if (!properties.isEnabled() || teamId == null) {
            return QuotaCheckResult.allow();
        }
        try {
            QuotaPolicy policy = policyOf(QuotaDimension.TEAM_KB_COUNT);
            if (!policy.isEnabled()) {
                return QuotaCheckResult.allow();
            }
            long count = knowledgeBaseRepository.countByTeamId(teamId);
            if (!policy.isExceeded(count, 1)) {
                return QuotaCheckResult.allow();
            }
            warnIfSoft(QuotaDimension.TEAM_KB_COUNT, policy, count, 1);
            Map<String, Object> violations = new LinkedHashMap<String, Object>();
            violations.put(QuotaDimension.TEAM_KB_COUNT.name(), policy.describe(count, 1));
            return QuotaCheckResult.of(policy.getMode() != QuotaPolicy.Mode.ENFORCE, violations);
        } catch (Exception e) {
            LOGGER.warn("【配额】团队 KB 数检查异常，放行 | teamId={}", teamId, e);
            return QuotaCheckResult.allow();
        }
    }

    /**
     * 查询某知识库当前的用量快照，供运维与前端展示。
     *
     * @param kbId   知识库 ID
     * @param teamId 团队 ID（可为空）
     * @return 各维度用量与上限
     */
    public Map<String, Object> describeUsage(Long kbId, Long teamId) {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("enabled", properties.isEnabled());
        for (QuotaDimension dimension : QuotaDimension.values()) {
            Map<String, Object> one = new LinkedHashMap<String, Object>();
            one.put("label", dimension.getLabel());
            one.put("scope", dimension.getScope().name());
            one.put("limit", properties.limitOf(dimension));
            one.put("mode", policyOf(dimension).getMode().name());
            try {
                one.put("current", currentUsageOf(dimension, kbId, teamId));
            } catch (Exception e) {
                // 单个维度算不出来不影响其它维度展示
                LOGGER.debug("【配额】用量统计失败 | dimension={}", dimension, e);
                one.put("current", null);
            }
            result.put(dimension.name(), one);
        }
        return result;
    }

    /**
     * 取某维度的当前用量。
     */
    private long currentUsageOf(QuotaDimension dimension, Long kbId, Long teamId) {
        switch (dimension) {
            case TEAM_KB_COUNT:
                return knowledgeBaseRepository.countByTeamId(teamId);
            case KB_ITEM_COUNT:
                // 统一用 long：countByKbId 返回 int，直接装箱会得到 Integer，
                // 与其它维度的 Long 混在同一个 Map 里会害到按类型判断的调用方。
                return kbId == null ? 0L : (long) knowledgeItemRepository.countByKbId(kbId);
            case KB_STORAGE_BYTES:
                return kbId == null ? 0L : knowledgeItemRepository.sumStorageBytesByKbId(kbId);
            case TEAM_DAILY_UPLOAD_COUNT:
                if (teamId == null) {
                    return 0L;
                }
                return knowledgeItemRepository.countTodayUploadsByTeam(
                        teamId,
                        knowledgeBaseRepository.findIdsByTeamId(teamId),
                        LocalDate.now().atStartOfDay());
            default:
                return 0L;
        }
    }

    /**
     * 由全局默认值构造某维度的策略。
     *
     * <p>当前实现只支持全局默认；按 KB 覆盖（{@code kb.ext_attrs.quota}）留待需要时再开，
     * 避免过度设计——方案允许「按团队/KB 覆盖」，但不是验收必需项。</p>
     */
    private QuotaPolicy policyOf(QuotaDimension dimension) {
        return new QuotaPolicy(dimension, properties.limitOf(dimension), properties.getDefaultMode());
    }

    /**
     * 软限命中时的告警日志。与硬限的 warn 区分开，便于运维按关键字统计误伤面。
     */
    private void warnIfSoft(QuotaDimension dimension, QuotaPolicy policy, long current, long delta) {
        if (policy.getMode() == QuotaPolicy.Mode.WARN) {
            LOGGER.warn("【配额】软限命中，已放行 | dimension={} | current={} | delta={} | limit={}",
                    dimension.name(), current, delta, policy.getLimit());
        }
    }
}
