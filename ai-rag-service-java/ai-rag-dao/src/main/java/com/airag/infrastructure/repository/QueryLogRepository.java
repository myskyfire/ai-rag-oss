package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.infrastructure.entity.QueryLogEntity;
import com.airag.infrastructure.mapper.QueryLogMapper;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Repository;

/**
 * 查询日志数据访问层。
 */
@Repository
public class QueryLogRepository {

    private final QueryLogMapper queryLogMapper;

    public QueryLogRepository(QueryLogMapper queryLogMapper) {
        this.queryLogMapper = queryLogMapper;
    }

    /**
     * 写入一条查询日志。
     */
    public void save(QueryLogEntity log) {
        if (log.getCreatedAt() == null) {
            log.setCreatedAt(LocalDateTime.now());
        }
        queryLogMapper.insert(log);
    }

    public void updateProvenance(Long queryLogId, Long provenanceId, String groundingStatus) {
        queryLogMapper.update(null,
            new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<QueryLogEntity>()
                .eq(QueryLogEntity::getId, queryLogId)
                .set(QueryLogEntity::getAnswerProvenanceId, provenanceId)
                .set(QueryLogEntity::getAnswerGroundingStatus, groundingStatus));
    }

    /**
     * 检索质量聚合：按时间窗（可选知识库）统计质量指标基数。
     *
     * <p>只做 SQL 聚合，不把明细拉回内存，避免日志量大时拖垮应用。</p>
     */
    public Map<String, Object> aggregateQuality(LocalDateTime from, LocalDateTime to, Long kbId) {
        QueryWrapper<QueryLogEntity> qw = new QueryWrapper<>();
        qw.select(
                "COUNT(*) AS total",
                "SUM(CASE WHEN result_count = 0 THEN 1 ELSE 0 END) AS zero_result",
                "SUM(CASE WHEN answer_grounding_status = 'INSUFFICIENT' THEN 1 ELSE 0 END) AS no_answer",
                "AVG(latency_ms) AS avg_latency",
                "SUM(top_score) AS top_score_sum",
                "COUNT(top_score) AS top_score_count");
        qw.ge("created_at", from).le("created_at", to);
        if (kbId != null) {
            qw.eq("kb_id", kbId);
        }
        List<Map<String, Object>> rows = queryLogMapper.selectMaps(qw);
        return rows.isEmpty() || rows.get(0) == null ? Map.of() : rows.get(0);
    }

    /** 检索质量聚合：按检索模式分组计数。 */
    public List<Map<String, Object>> countBySearchMode(LocalDateTime from, LocalDateTime to, Long kbId) {
        QueryWrapper<QueryLogEntity> qw = new QueryWrapper<>();
        qw.select("search_mode AS search_mode", "COUNT(*) AS cnt");
        qw.ge("created_at", from).le("created_at", to);
        if (kbId != null) {
            qw.eq("kb_id", kbId);
        }
        qw.isNotNull("search_mode");
        qw.groupBy("search_mode");
        return queryLogMapper.selectMaps(qw);
    }

    /** 检索质量聚合：只取召回来源 JSON 列，样本量受限，避免全表扫描。 */
    public List<String> listRecallSourcesJson(LocalDateTime from, LocalDateTime to, Long kbId, int limit) {
        QueryWrapper<QueryLogEntity> qw = new QueryWrapper<>();
        qw.select("recall_sources").ge("created_at", from).le("created_at", to);
        if (kbId != null) {
            qw.eq("kb_id", kbId);
        }
        qw.isNotNull("recall_sources");
        qw.last("LIMIT " + limit);
        return queryLogMapper.selectObjs(qw).stream()
                .filter(java.util.Objects::nonNull)
                .map(Object::toString)
                .collect(Collectors.toList());
    }

    /**
     * 按 ID 查询日志。
     */
    public QueryLogEntity findById(Long id) {
        return queryLogMapper.selectById(id);
    }

    /**
     * 按 traceId 查询日志。
     */
    public List<QueryLogEntity> findByTraceId(String traceId) {
        return queryLogMapper.selectList(
            new LambdaQueryWrapper<QueryLogEntity>()
                .eq(QueryLogEntity::getTraceId, traceId)
                .orderByDesc(QueryLogEntity::getCreatedAt)
        );
    }

    /**
     * 为评测导入查询日志（支持多条件过滤）。
     *
     * @param kbId         知识库 ID（可选）
     * @param queryType    查询类型（可选）
     * @param dateStart    起始日期 yyyy-MM-dd（可选）
     * @param dateEnd      截止日期 yyyy-MM-dd（可选）
     * @param limit        最大返回条数
     * @param minResultCount 最小结果数阈值
     * @return 符合条件的日志列表
     */
    public List<QueryLogEntity> findAllForEval(Long kbId, String queryType,
                                                String dateStart, String dateEnd,
                                                int limit, int minResultCount) {
        LambdaQueryWrapper<QueryLogEntity> qw = new LambdaQueryWrapper<>();
        if (kbId != null) {
            qw.eq(QueryLogEntity::getKbId, kbId);
        }
        if (queryType != null && !queryType.isBlank()) {
            qw.eq(QueryLogEntity::getQueryType, queryType);
        }
        if (dateStart != null && !dateStart.isBlank()) {
            qw.ge(QueryLogEntity::getCreatedAt, LocalDateTime.parse(dateStart + "T00:00:00"));
        }
        if (dateEnd != null && !dateEnd.isBlank()) {
            qw.le(QueryLogEntity::getCreatedAt, LocalDateTime.parse(dateEnd + "T23:59:59"));
        }
        qw.ge(QueryLogEntity::getResultCount, minResultCount);
        qw.orderByDesc(QueryLogEntity::getCreatedAt);
        qw.last("LIMIT " + limit);
        return queryLogMapper.selectList(qw);
    }
}
