package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.TrialUsageEntity;
import com.airag.infrastructure.mapper.TrialUsageMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 平台试用 token 用量仓储。
 *
 * <p>累加采用原子 UPDATE（列自增）避免并发丢失；影响 0 行时 INSERT 当日记录。
 * 唯一键 (team_id, model_id, usage_date) 保证一天一模型一行。</p>
 */
@Repository
public class TrialUsageRepository {

    private final TrialUsageMapper mapper;

    public TrialUsageRepository(TrialUsageMapper mapper) {
        this.mapper = mapper;
    }

    /** 累加一次调用用量。 */
    public void accumulate(Long teamId, Long modelId, String modelType,
                           long promptTokens, long completionTokens, long totalTokens) {
        LocalDate today = LocalDate.now();
        LambdaUpdateWrapper<TrialUsageEntity> uw = new LambdaUpdateWrapper<TrialUsageEntity>()
                .eq(TrialUsageEntity::getTeamId, teamId)
                .eq(TrialUsageEntity::getModelId, modelId)
                .eq(TrialUsageEntity::getUsageDate, today)
                .setSql("prompt_tokens = prompt_tokens + {0}", promptTokens)
                .setSql("completion_tokens = completion_tokens + {0}", completionTokens)
                .setSql("total_tokens = total_tokens + {0}", totalTokens)
                .setSql("call_count = call_count + 1")
                .set(TrialUsageEntity::getUpdatedAt, LocalDateTime.now());
        int rows = mapper.update(null, uw);
        if (rows == 0) {
            TrialUsageEntity e = new TrialUsageEntity();
            e.setTeamId(teamId);
            e.setModelId(modelId);
            e.setModelType(modelType);
            e.setUsageDate(today);
            e.setPromptTokens(promptTokens);
            e.setCompletionTokens(completionTokens);
            e.setTotalTokens(totalTokens);
            e.setCallCount(1L);
            e.setUpdatedAt(LocalDateTime.now());
            try {
                mapper.insert(e);
            } catch (Exception ignore) {
                // 并发下唯一键冲突：另一线程已插入，重试一次原子累加
                mapper.update(null, uw);
            }
        }
    }

    /** 查询某团队某类型模型今日已用 token（跨该类型所有试用模型求和）。 */
    public long sumTodayByTeamAndType(Long teamId, String modelType, LocalDate date) {
        List<TrialUsageEntity> rows = mapper.selectList(new LambdaQueryWrapper<TrialUsageEntity>()
                .eq(TrialUsageEntity::getTeamId, teamId)
                .eq(TrialUsageEntity::getModelType, modelType)
                .eq(TrialUsageEntity::getUsageDate, date));
        long sum = 0L;
        for (TrialUsageEntity e : rows) {
            if (e.getTotalTokens() != null) sum += e.getTotalTokens();
        }
        return sum;
    }

    /** 查询某团队某类型模型当月已用 token。 */
    public long sumMonthByTeamAndType(Long teamId, String modelType, LocalDate monthStart, LocalDate monthEnd) {
        List<TrialUsageEntity> rows = mapper.selectList(new LambdaQueryWrapper<TrialUsageEntity>()
                .eq(TrialUsageEntity::getTeamId, teamId)
                .eq(TrialUsageEntity::getModelType, modelType)
                .ge(TrialUsageEntity::getUsageDate, monthStart)
                .le(TrialUsageEntity::getUsageDate, monthEnd));
        long sum = 0L;
        for (TrialUsageEntity e : rows) {
            if (e.getTotalTokens() != null) sum += e.getTotalTokens();
        }
        return sum;
    }

    /** 查询用量明细（可按团队过滤），用于统计展示。 */
    public List<TrialUsageEntity> findUsage(Long teamId, LocalDate from, LocalDate to, int limit) {
        LambdaQueryWrapper<TrialUsageEntity> q = new LambdaQueryWrapper<TrialUsageEntity>()
                .ge(from != null, TrialUsageEntity::getUsageDate, from)
                .le(to != null, TrialUsageEntity::getUsageDate, to)
                .eq(teamId != null, TrialUsageEntity::getTeamId, teamId)
                .orderByDesc(TrialUsageEntity::getUsageDate)
                .last("limit " + Math.max(1, Math.min(limit, 1000)));
        return mapper.selectList(q);
    }
}
