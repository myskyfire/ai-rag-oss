package com.airag.application.search;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.domain.search.vo.SearchQualityVO;
import com.airag.infrastructure.repository.QueryLogRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 检索质量指标用例。
 *
 * <p>只读聚合，不影响检索主链路。所有异常都降级为空指标，不向上抛。</p>
 *
 * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 4。</p>
 */
@Component
public class SearchQualityUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchQualityUseCase.class);

    /** 召回来源分布的最大采样条数，避免大表扫描。 */
    private static final int RECALL_SOURCE_SAMPLE_LIMIT = 2000;
    /** 未指定窗口时的默认统计天数。 */
    private static final int DEFAULT_WINDOW_DAYS = 7;

    private final QueryLogRepository queryLogRepository;

    public SearchQualityUseCase(QueryLogRepository queryLogRepository) {
        this.queryLogRepository = queryLogRepository;
    }

    /**
     * 查询检索质量指标。
     *
     * @param from 起始日期 yyyy-MM-dd（含）；为空则默认 7 天前
     * @param to   截止日期 yyyy-MM-dd（含）；为空则今天
     * @param kbId 知识库 ID；为空表示不按知识库过滤
     */
    public SearchQualityVO getQuality(String from, String to, Long kbId) {
        LocalDateTime fromTime;
        LocalDateTime toTime;
        try {
            LocalDate fromDate = (from == null || from.isBlank())
                    ? LocalDate.now().minusDays(DEFAULT_WINDOW_DAYS) : LocalDate.parse(from);
            LocalDate toDate = (to == null || to.isBlank()) ? LocalDate.now() : LocalDate.parse(to);
            fromTime = fromDate.atStartOfDay();
            toTime = toDate.atTime(23, 59, 59);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("日期格式必须为 yyyy-MM-dd");
        }
        if (fromTime.isAfter(toTime)) {
            throw new IllegalArgumentException("起始日期不能晚于截止日期");
        }

        SearchQualityVO vo = new SearchQualityVO();
        vo.setFrom(fromTime.toString());
        vo.setTo(toTime.toString());
        vo.setKbId(kbId);

        try {
            Map<String, Object> agg = queryLogRepository.aggregateQuality(fromTime, toTime, kbId);
            long total = toLong(agg.get("total"));
            vo.setTotalSearches(total);
            vo.setZeroResultSearches(toLong(agg.get("zero_result")));
            vo.setNoAnswerSearches(toLong(agg.get("no_answer")));
            vo.setAvgLatencyMs(toDouble(agg.get("avg_latency")));
            long scoreCount = toLong(agg.get("top_score_count"));
            if (scoreCount > 0) {
                vo.setAvgTopScore(toDouble(agg.get("top_score_sum")) / scoreCount);
            }
            if (total > 0) {
                vo.setZeroResultRate((double) vo.getZeroResultSearches() / total);
                vo.setNoAnswerRate((double) vo.getNoAnswerSearches() / total);
            }
        } catch (Exception e) {
            LOGGER.warn("【检索质量】聚合统计失败，返回空指标 | error={}", e.getMessage());
        }

        vo.setSearchModeDistribution(loadSearchModeDistribution(fromTime, toTime, kbId));
        fillRecallSourceDistribution(vo, fromTime, toTime, kbId);
        return vo;
    }

    private Map<String, Long> loadSearchModeDistribution(LocalDateTime from, LocalDateTime to, Long kbId) {
        Map<String, Long> result = new LinkedHashMap<>();
        try {
            for (Map<String, Object> row : queryLogRepository.countBySearchMode(from, to, kbId)) {
                Object mode = row.get("search_mode");
                if (mode != null) {
                    result.put(mode.toString(), toLong(row.get("cnt")));
                }
            }
        } catch (Exception e) {
            LOGGER.warn("【检索质量】检索模式分布统计失败 | error={}", e.getMessage());
        }
        return result;
    }

    private void fillRecallSourceDistribution(SearchQualityVO vo, LocalDateTime from,
                                              LocalDateTime to, Long kbId) {
        Map<String, Long> result = new LinkedHashMap<>();
        long sampleSize = 0;
        try {
            List<String> jsonList = queryLogRepository.listRecallSourcesJson(
                    from, to, kbId, RECALL_SOURCE_SAMPLE_LIMIT);
            sampleSize = jsonList.size();
            for (String json : jsonList) {
                JSONObject obj = JSONUtil.parseObj(json);
                for (String key : obj.keySet()) {
                    long count = obj.getLong(key, 0L);
                    result.merge(key, count, Long::sum);
                }
            }
        } catch (Exception e) {
            // JSON 列格式异常不应影响主指标，记录后跳过
            LOGGER.warn("【检索质量】召回来源分布统计失败 | error={}", e.getMessage());
        }
        vo.setRecallSourceDistribution(result);
        vo.setRecallSourceSampleSize(sampleSize);
    }

    private static long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return 0L;
    }

    private static double toDouble(Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        return 0d;
    }
}
