package com.airag.application.quota;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.quota.QuotaService;
import com.airag.infrastructure.entity.TeamEntity;
import com.airag.infrastructure.entity.TeamStorageQuotaEntity;
import com.airag.infrastructure.repository.TeamRepository;
import com.airag.infrastructure.repository.TeamStorageQuotaRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 团队存储额度用例。
 *
 * <p>中台为团队提供存储但不无限买单：默认 10GB 由中台承担，超额需团队自费，故超额硬拦截。
 * 平台管理员可查看所有团队的「额度 / 已用」并为单个团队调整额度（付费扩容入口）；
 * 团队成员可查看自己团队的额度与已用。</p>
 */
@Service
public class QuotaUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(QuotaUseCase.class);

    private final QuotaService quotaService;
    private final TeamStorageQuotaRepository quotaRepository;
    private final TeamRepository teamRepository;

    public QuotaUseCase(QuotaService quotaService,
                        TeamStorageQuotaRepository quotaRepository,
                        TeamRepository teamRepository) {
        this.quotaService = quotaService;
        this.quotaRepository = quotaRepository;
        this.teamRepository = teamRepository;
    }

    /**
     * 平台管理员视图：列出所有团队的存储额度与已用。
     *
     * <p>只展示协作团队，跳过注册时生成的个人空间——个人空间不纳入团队额度体系。</p>
     */
    public Map<String, Object> listTeamQuotas() {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        for (TeamEntity team : teamRepository.listAll()) {
            if (team.getTeamCode() != null && team.getTeamCode().startsWith("personal-")) {
                continue;
            }
            Long teamId = team.getId();
            long limit = quotaService.limitOfTeam(teamId);
            long used = quotaService.usedBytesOfTeam(teamId);
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("teamId", teamId);
            row.put("teamName", team.getTeamName());
            row.put("teamCode", team.getTeamCode());
            row.put("quotaBytes", limit);
            row.put("usedBytes", used);
            row.put("percent", limit > 0 ? Math.min(100, Math.round(used * 100.0 / limit)) : 0);
            row.put("customized", quotaRepository.findByTeamId(teamId) != null);
            rows.add(row);
        }
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("teams", rows);
        return result;
    }

    /**
     * 平台管理员：调整某团队存储额度（付费扩容入口）。校验后落库，上传链路下次读取即生效。
     *
     * @param body {teamId, quotaBytes, updatedBy}
     * @return 更新后的该团队额度快照
     */
    public Map<String, Object> updateTeamQuota(Map<String, Object> body) {
        if (body == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "请求体不能为空");
        }
        Long teamId = longOf(body.get("teamId"), null, "teamId");
        if (teamId == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "teamId 不能为空");
        }
        if (teamRepository.findById(teamId) == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "团队不存在");
        }
        long quotaBytes = longOf(body.get("quotaBytes"), null, "quotaBytes");
        if (quotaBytes < 0) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "quotaBytes 必须是非负整数");
        }
        TeamStorageQuotaEntity entity = new TeamStorageQuotaEntity();
        entity.setTeamId(teamId);
        entity.setQuotaBytes(quotaBytes);
        Object admin = body.get("updatedBy");
        if (admin != null) {
            try { entity.setUpdatedBy(Long.valueOf(String.valueOf(admin))); } catch (NumberFormatException ignored) { }
        }
        quotaRepository.save(entity);
        LOGGER.info("【配额】团队存储额度已更新并生效 | teamId={} | quotaBytes={} | admin={}",
                teamId, quotaBytes, entity.getUpdatedBy());
        return quotaService.describeUsage(teamId);
    }

    /**
     * 团队成员视图：查询自己团队的额度与已用。
     *
     * <p>只读聚合；统计失败时 usedBytes 为 null，不影响额度展示。</p>
     */
    public Map<String, Object> describeMyUsage(Long teamId) {
        return quotaService.describeUsage(teamId);
    }

    private static Long longOf(Object raw, Long def, String field) {
        if (raw == null || String.valueOf(raw).isBlank()) return def;
        try {
            return Long.parseLong(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCodes.BAD_REQUEST, field + " 必须是整数");
        }
    }
}
