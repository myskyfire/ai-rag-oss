package com.airag.application.quota;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.model.dto.TrialQuotaCommand;
import com.airag.infrastructure.entity.TrialQuotaEntity;
import com.airag.infrastructure.entity.TrialUsageEntity;
import com.airag.infrastructure.repository.TrialQuotaRepository;
import com.airag.infrastructure.repository.TrialUsageRepository;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 平台试用额度用例：额度配置 CRUD、用量统计、调用前额度校验。
 *
 * <p>混合额度口径：团队自带 Key 模型不计平台额度；source=trial 的平台试用模型才计入。
 * 校验按模型类型的「每团队每日/每月 token 上限」判断，0 表示不限；
 * WARN 只告警放行，ENFORCE 超限拒绝。</p>
 */
@Component
public class TrialQuotaUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(TrialQuotaUseCase.class);

    private final TrialQuotaRepository quotaRepository;
    private final TrialUsageRepository usageRepository;

    public TrialQuotaUseCase(TrialQuotaRepository quotaRepository,
                             TrialUsageRepository usageRepository) {
        this.quotaRepository = quotaRepository;
        this.usageRepository = usageRepository;
    }

    // ══════════════ 额度配置（平台管理面）══════════════

    public List<Map<String, Object>> listQuotas() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (TrialQuotaEntity e : quotaRepository.findAll()) {
            out.add(quotaToMap(e));
        }
        return out;
    }

    public Map<String, Object> upsertQuota(TrialQuotaCommand command) {
        if (command.getModelType() == null || command.getModelType().isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "modelType 不能为空");
        }
        String mode = command.getMode() == null || command.getMode().isBlank()
                ? TrialQuotaEntity.MODE_WARN : command.getMode().toUpperCase();
        if (!TrialQuotaEntity.MODE_WARN.equals(mode) && !TrialQuotaEntity.MODE_ENFORCE.equals(mode)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "mode 只能是 WARN 或 ENFORCE");
        }
        TrialQuotaEntity existing = quotaRepository.findByType(command.getModelType());
        TrialQuotaEntity entity = existing != null ? existing : new TrialQuotaEntity();
        entity.setModelType(command.getModelType());
        entity.setDailyTokenLimit(nonNegative(command.getDailyTokenLimit(), 0L));
        entity.setMonthlyTokenLimit(nonNegative(command.getMonthlyTokenLimit(), 0L));
        entity.setMode(mode);
        entity.setEnabled(command.getEnabled() == null ? 1 : command.getEnabled());
        entity.setRemark(command.getRemark());
        if (existing != null) {
            quotaRepository.update(entity);
        } else {
            quotaRepository.insert(entity);
        }
        return quotaToMap(entity);
    }

    public void deleteQuota(Long id) {
        quotaRepository.delete(id);
    }

    // ══════════════ 用量统计（平台/团队）══════════════

    /** 平台视角：全部用量明细；团队视角：仅本团队。 */
    public Map<String, Object> usage(Long teamId, int limit) {
        List<TrialUsageEntity> rows = usageRepository.findUsage(teamId, null, null, limit);
        long total = 0L;
        List<Map<String, Object>> items = new ArrayList<>();
        for (TrialUsageEntity e : rows) {
            long t = e.getTotalTokens() == null ? 0L : e.getTotalTokens();
            total += t;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", str(e.getId()));
            item.put("teamId", str(e.getTeamId()));
            item.put("modelId", str(e.getModelId()));
            item.put("modelType", e.getModelType());
            item.put("usageDate", e.getUsageDate() == null ? null : e.getUsageDate().toString());
            item.put("promptTokens", e.getPromptTokens());
            item.put("completionTokens", e.getCompletionTokens());
            item.put("totalTokens", e.getTotalTokens());
            item.put("callCount", e.getCallCount());
            items.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalTokens", total);
        out.put("items", items);
        return out;
    }

    /** 团队视角：某模型类型今日/本月已用 token 与上限（供前端展示进度）。 */
    public Map<String, Object> teamUsage(Long teamId, String modelType) {
        LocalDate today = LocalDate.now();
        LocalDate monthStart = today.withDayOfMonth(1);
        LocalDate monthEnd = today.withDayOfMonth(today.lengthOfMonth());
        long dayUsed = usageRepository.sumTodayByTeamAndType(teamId, modelType, today);
        long monthUsed = usageRepository.sumMonthByTeamAndType(teamId, modelType, monthStart, monthEnd);
        TrialQuotaEntity q = quotaRepository.findByType(modelType);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("modelType", modelType);
        out.put("dayUsed", dayUsed);
        out.put("monthUsed", monthUsed);
        out.put("dayLimit", q == null ? 0L : nvl(q.getDailyTokenLimit()));
        out.put("monthLimit", q == null ? 0L : nvl(q.getMonthlyTokenLimit()));
        out.put("mode", q == null ? TrialQuotaEntity.MODE_WARN : q.getMode());
        out.put("enabled", q == null || q.getEnabled() == null || q.getEnabled() == 1);
        return out;
    }

    // ══════════════ 调用前额度校验（供问答主链路接入）══════════════

    /**
     * 校验团队对某类型试用模型的调用是否超出额度。
     *
     * @return check result：allowed / reason / usedDay / dayLimit
     */
    public Map<String, Object> checkQuota(Long teamId, String modelType) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("allowed", true);
        out.put("reason", null);
        if (teamId == null || modelType == null) return out;
        TrialQuotaEntity q = quotaRepository.findByType(modelType);
        if (q == null || q.getEnabled() == null || q.getEnabled() != 1) return out;

        LocalDate today = LocalDate.now();
        long dayUsed = usageRepository.sumTodayByTeamAndType(teamId, modelType, today);
        long dayLimit = nvl(q.getDailyTokenLimit());
        out.put("usedDay", dayUsed);
        out.put("dayLimit", dayLimit);

        boolean overDaily = dayLimit > 0 && dayUsed >= dayLimit;
        if (overDaily) {
            boolean enforce = TrialQuotaEntity.MODE_ENFORCE.equals(q.getMode());
            out.put("allowed", !enforce);
            out.put("reason", "团队今日「" + modelType + "」试用 token 已达上限 " + dayLimit
                    + "（已用 " + dayUsed + "）" + (enforce ? "，调用被拦截" : "，本次仍放行"));
            LOGGER.warn("【试用额度】超限 | teamId={} | modelType={} | used={} | limit={} | mode={}",
                    teamId, modelType, dayUsed, dayLimit, q.getMode());
        }
        return out;
    }

    private Map<String, Object> quotaToMap(TrialQuotaEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", str(e.getId()));
        m.put("modelType", e.getModelType());
        m.put("dailyTokenLimit", e.getDailyTokenLimit());
        m.put("monthlyTokenLimit", e.getMonthlyTokenLimit());
        m.put("mode", e.getMode());
        m.put("enabled", e.getEnabled());
        m.put("remark", e.getRemark());
        return m;
    }

    private static long nonNegative(Long v, long def) {
        return v == null ? def : Math.max(0L, v);
    }
    private static long nvl(Long v) { return v == null ? 0L : v; }
    private static String str(Long v) { return v == null ? null : String.valueOf(v); }
}
