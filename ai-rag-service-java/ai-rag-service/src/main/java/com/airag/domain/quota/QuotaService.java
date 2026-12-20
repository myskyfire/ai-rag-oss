package com.airag.domain.quota;

import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.TeamStorageQuotaEntity;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.TeamStorageQuotaRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 存储配额检查服务——只保留「团队存储额度」一个维度。
 *
 * <p>中台提供存储但不为业务方的存储无限买单：每个团队默认 10GB 由中台承担，超额部分
 * 需团队自行承担费用，因此超额时硬拦截上传（不是告警放行）。平台管理员可为单个团队
 * 调整额度作为付费扩容入口。</p>
 *
 * <h3>两条约束</h3>
 * <ol>
 *   <li><b>检查必须在写对象存储之前</b>——否则超限时对象已落 MinIO，产生孤儿文件。</li>
 *   <li><b>统计异常 fail-open 放行</b>——配额是治理手段不是可用性依赖，DB 抖动时若因
 *       查不出用量就拒绝上传，会把治理能力变成故障放大器。</li>
 * </ol>
 */
@Service
public class QuotaService {

    private static final Logger LOGGER = LoggerFactory.getLogger(QuotaService.class);

    private final QuotaProperties properties;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final KnowledgeItemRepository knowledgeItemRepository;
    private final TeamStorageQuotaRepository teamStorageQuotaRepository;

    public QuotaService(QuotaProperties properties,
                        KnowledgeBaseRepository knowledgeBaseRepository,
                        KnowledgeItemRepository knowledgeItemRepository,
                        TeamStorageQuotaRepository teamStorageQuotaRepository) {
        this.properties = properties;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.knowledgeItemRepository = knowledgeItemRepository;
        this.teamStorageQuotaRepository = teamStorageQuotaRepository;
    }

    /**
     * 上传文档前的团队存储额度检查。
     *
     * @param kbId      目标知识库 ID（用于反查 teamId）
     * @param teamId    团队 ID，可为空；为空时按 kbId 反查，仍为空则放行
     * @param fileBytes 本次文件字节数
     * @return 检查结果；{@link QuotaCheckResult#isAllowed()} 为 false 时调用方应拒绝上传
     */
    public QuotaCheckResult checkUpload(Long kbId, Long teamId, long fileBytes) {
        if (!properties.isEnabled()) {
            return QuotaCheckResult.allow();
        }
        Long resolvedTeam = teamId;
        if (resolvedTeam == null && kbId != null) {
            try {
                KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(kbId);
                resolvedTeam = kb == null ? null : kb.getTeamId();
            } catch (Exception e) {
                LOGGER.debug("【配额】反查 teamId 失败 | kbId={}", kbId, e);
            }
        }
        if (resolvedTeam == null) {
            // 无团队归属（个人空间等）不纳入团队额度管控
            return QuotaCheckResult.allow();
        }
        try {
            long limit = limitOfTeam(resolvedTeam);
            long used = usedBytesOfTeam(resolvedTeam);
            QuotaPolicy policy = new QuotaPolicy(QuotaDimension.TEAM_STORAGE_BYTES, limit);
            if (policy.isExceeded(used, fileBytes)) {
                Map<String, Object> violations = new LinkedHashMap<String, Object>();
                violations.put(QuotaDimension.TEAM_STORAGE_BYTES.name(), policy.describe(used, fileBytes));
                LOGGER.warn("【配额】团队存储超额，拦截上传 | teamId={} | used={} | delta={} | limit={}",
                        resolvedTeam, used, fileBytes, limit);
                return QuotaCheckResult.of(false, violations);
            }
        } catch (Exception e) {
            LOGGER.warn("【配额】存储检查异常，放行本次上传 | teamId={}", resolvedTeam, e);
            return QuotaCheckResult.allow();
        }
        return QuotaCheckResult.allow();
    }

    /**
     * 取团队存储额度：优先团队单独配置，未配置则用默认值（10GB）。
     */
    public long limitOfTeam(Long teamId) {
        TeamStorageQuotaEntity entity = teamStorageQuotaRepository.findByTeamId(teamId);
        if (entity != null && entity.getQuotaBytes() != null) {
            return entity.getQuotaBytes();
        }
        return properties.getDefaultStorageBytes();
    }

    /**
     * 统计团队当前已用存储字节：团队下所有 KB 的未删除条目关联文件大小之和（fileId 去重）。
     */
    public long usedBytesOfTeam(Long teamId) {
        if (teamId == null) {
            return 0L;
        }
        List<Long> kbIds = knowledgeBaseRepository.findIdsByTeamId(teamId);
        return knowledgeItemRepository.sumStorageBytesByKbIds(kbIds);
    }

    /**
     * 查询某团队的额度与已用快照（供前端展示「限额多少 G / 已用多少 G」）。
     */
    public Map<String, Object> describeUsage(Long teamId) {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("teamId", teamId);
        result.put("enabled", properties.isEnabled());
        long limit = limitOfTeam(teamId);
        result.put("quotaBytes", limit);
        try {
            result.put("usedBytes", usedBytesOfTeam(teamId));
        } catch (Exception e) {
            LOGGER.debug("【配额】团队用量统计失败 | teamId={}", teamId, e);
            result.put("usedBytes", null);
        }
        return result;
    }
}
