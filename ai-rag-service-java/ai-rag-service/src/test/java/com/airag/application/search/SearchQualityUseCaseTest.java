package com.airag.application.search;

import com.airag.common.exception.BizException;
import com.airag.domain.search.vo.SearchQualityVO;
import com.airag.infrastructure.repository.QueryLogRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SearchQualityUseCaseTest {

    @Mock
    private QueryLogRepository queryLogRepository;

    private SearchQualityUseCase useCase;

    @BeforeEach
    void setUp() {
        useCase = new SearchQualityUseCase(queryLogRepository);
    }

    @Test
    void computesRatesAndAverageScoreFromAggregate() {
        when(queryLogRepository.aggregateQuality(any(), any(), any()))
                .thenReturn(Map.of(
                        "total", 100L,
                        "zero_result", 12L,
                        "no_answer", 5L,
                        "avg_latency", 320.0,
                        "top_score_sum", 60.0,
                        "top_score_count", 100L));
        when(queryLogRepository.countBySearchMode(any(), any(), any())).thenReturn(List.of());
        when(queryLogRepository.listRecallSourcesJson(any(), any(), any(), anyInt())).thenReturn(List.of());

        SearchQualityVO vo = useCase.getQuality("2026-11-01", "2026-11-20", null);

        assertEquals(100L, vo.getTotalSearches());
        assertEquals(12L, vo.getZeroResultSearches());
        assertEquals(0.12, vo.getZeroResultRate(), 1e-9);
        assertEquals(5L, vo.getNoAnswerSearches());
        assertEquals(0.05, vo.getNoAnswerRate(), 1e-9);
        assertEquals(320.0, vo.getAvgLatencyMs(), 1e-9);
        assertEquals(0.6, vo.getAvgTopScore(), 1e-9);
    }

    @Test
    void leavesAvgTopScoreNullWhenNoScoredSamples() {
        when(queryLogRepository.aggregateQuality(any(), any(), any()))
                .thenReturn(Map.of("total", 3L, "zero_result", 3L, "top_score_count", 0L));
        when(queryLogRepository.countBySearchMode(any(), any(), any())).thenReturn(List.of());
        when(queryLogRepository.listRecallSourcesJson(any(), any(), any(), anyInt())).thenReturn(List.of());

        SearchQualityVO vo = useCase.getQuality(null, null, 42L);

        assertNull(vo.getAvgTopScore());
        assertEquals(1.0, vo.getZeroResultRate(), 1e-9);
        assertEquals(42L, vo.getKbId());
    }

    @Test
    void aggregatesRecallSourceDistributionAcrossSamples() {
        when(queryLogRepository.aggregateQuality(any(), any(), any())).thenReturn(Map.of("total", 2L));
        when(queryLogRepository.countBySearchMode(any(), any(), any()))
                .thenReturn(List.of(Map.of("search_mode", "hybrid", "cnt", 2L)));
        when(queryLogRepository.listRecallSourcesJson(any(), any(), any(), anyInt()))
                .thenReturn(List.of(
                        "{\"vector\":2,\"keyword\":1}",
                        "{\"vector\":1,\"title\":3}"));

        SearchQualityVO vo = useCase.getQuality("2026-11-01", "2026-11-02", null);

        assertEquals(3L, vo.getRecallSourceDistribution().get("vector"));
        assertEquals(1L, vo.getRecallSourceDistribution().get("keyword"));
        assertEquals(3L, vo.getRecallSourceDistribution().get("title"));
        assertEquals(2L, vo.getRecallSourceSampleSize());
        assertEquals(2L, vo.getSearchModeDistribution().get("hybrid"));
    }

    @Test
    void survivesMalformedRecallSourceJson() {
        when(queryLogRepository.aggregateQuality(any(), any(), any())).thenReturn(Map.of("total", 1L));
        when(queryLogRepository.countBySearchMode(any(), any(), any())).thenReturn(List.of());
        when(queryLogRepository.listRecallSourcesJson(any(), any(), any(), anyInt()))
                .thenReturn(List.of("not-a-json"));

        SearchQualityVO vo = useCase.getQuality("2026-11-01", "2026-11-02", null);

        // 主指标不受影响，分布为空
        assertEquals(1L, vo.getTotalSearches());
        assertTrue(vo.getRecallSourceDistribution().isEmpty());
    }

    @Test
    void degradesToEmptyMetricsWhenAggregateFails() {
        when(queryLogRepository.aggregateQuality(any(), any(), any()))
                .thenThrow(new IllegalStateException("db down"));
        when(queryLogRepository.countBySearchMode(any(), any(), any())).thenReturn(List.of());
        when(queryLogRepository.listRecallSourcesJson(any(), any(), any(), anyInt())).thenReturn(List.of());

        SearchQualityVO vo = useCase.getQuality("2026-11-01", "2026-11-02", null);

        assertEquals(0L, vo.getTotalSearches());
        assertEquals(0.0, vo.getZeroResultRate(), 1e-9);
    }

    @Test
    void rejectsInvalidDateAndInvertedRange() {
        assertThrows(IllegalArgumentException.class,
                () -> useCase.getQuality("2026/11/01", "2026-11-02", null));
        assertThrows(IllegalArgumentException.class,
                () -> useCase.getQuality("2026-11-20", "2026-11-01", null));
    }
}
