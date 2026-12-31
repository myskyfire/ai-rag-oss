package com.airag.domain.search.service;

import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.search.dto.SearchRequest;
import com.airag.domain.search.port.LexicalStore;
import com.airag.domain.search.port.VectorStore;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SearchDomainServiceParallelRecallTest {

    @AfterEach
    void clearTrace() {
        TraceIdHolder.clear();
    }

    @Test
    void shouldRunRecallTasksConcurrentlyAndPropagateTraceId() {
        SearchDomainService service = newService(true, 1500);
        TraceIdHolder.set("trace-parallel-1");
        // 三路互相等待：只有真正并行执行才能同时通过 latch
        CountDownLatch latch = new CountDownLatch(3);
        AtomicReference<String> workerTraceId = new AtomicReference<>();

        List<SearchDomainService.RecallTask> tasks = List.of(
            task("vector", () -> {
                workerTraceId.set(TraceIdHolder.getOrCreate());
                return await(latch, "v");
            }),
            task("bm25", () -> await(latch, "b")),
            task("title", () -> await(latch, "t"))
        );

        long start = System.currentTimeMillis();
        Map<String, List<SearchHitVO>> result = service.runRecallTasks(tasks);
        long elapsed = System.currentTimeMillis() - start;

        assertTrue(elapsed < 1200, "三路应并行执行，实际耗时 " + elapsed + "ms");
        assertEquals("trace-parallel-1", workerTraceId.get(), "子线程应继承调用方 traceId");
        assertEquals("trace-parallel-1", TraceIdHolder.getOrCreate(), "调用方 traceId 不应被清除");
        assertEquals("v", result.get("vector").get(0).getChunkId());
        assertEquals("b", result.get("bm25").get(0).getChunkId());
        assertEquals("t", result.get("title").get(0).getChunkId());
        service.shutdownRecallExecutor();
    }

    @Test
    void shouldIsolateFailedRecallTask() {
        SearchDomainService service = newService(true, 1500);
        Map<String, List<SearchHitVO>> result = service.runRecallTasks(List.of(
            task("vector", () -> {
                throw new IllegalStateException("backend down");
            }),
            task("bm25", () -> List.of(hit("b"))),
            task("title", () -> List.of(hit("t")))
        ));

        assertTrue(result.get("vector").isEmpty(), "失败路降级为空，不影响其余路");
        assertEquals("b", result.get("bm25").get(0).getChunkId());
        assertEquals("t", result.get("title").get(0).getChunkId());
        service.shutdownRecallExecutor();
    }

    @Test
    void shouldDegradeTimedOutRecallWithoutBlockingOthers() {
        SearchDomainService service = newService(true, 200);

        long start = System.currentTimeMillis();
        Map<String, List<SearchHitVO>> result = service.runRecallTasks(List.of(
            task("vector", () -> {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return List.of(hit("slow"));
            }),
            task("bm25", () -> List.of(hit("fast")))
        ));
        long elapsed = System.currentTimeMillis() - start;

        assertTrue(elapsed < 800, "超时路不应拖慢整体，实际耗时 " + elapsed + "ms");
        assertTrue(result.get("vector").isEmpty(), "超时路降级为空");
        assertEquals("fast", result.get("bm25").get(0).getChunkId());
        service.shutdownRecallExecutor();
    }

    @Test
    void shouldFallbackToSerialWhenParallelDisabled() {
        SearchDomainService service = newService(false, 1500);
        List<String> order = new ArrayList<>();

        Map<String, List<SearchHitVO>> result = service.runRecallTasks(List.of(
            task("vector", () -> {
                order.add("vector");
                return List.of(hit("v"));
            }),
            task("bm25", () -> {
                order.add("bm25");
                return List.of(hit("b"));
            })
        ));

        assertEquals(List.of("vector", "bm25"), order, "关闭并行开关后应按声明顺序执行");
        assertEquals(2, result.size());
        assertEquals("v", result.get("vector").get(0).getChunkId());
        service.shutdownRecallExecutor();
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldRecallFourChannelsConcurrentlyInMultiRecall() throws Exception {
        VectorStore vectorStore = mock(VectorStore.class);
        LexicalStore lexicalStore = mock(LexicalStore.class);
        when(vectorStore.vectorSearch(anyString(), any(), any(), anyInt(), any(), any(), any()))
            .thenAnswer(inv -> { sleep(300); return List.of(hitWithItem("vector-hit", "item-1")); });
        when(lexicalStore.searchByQuery(anyString(), any(), any(), anyInt(), any()))
            .thenAnswer(inv -> { sleep(300); return List.of(hitWithItem("bm25-hit", "item-2")); });
        when(lexicalStore.searchByTitle(anyString(), any(), any(), anyInt(), any()))
            .thenAnswer(inv -> { sleep(300); return List.of(hitWithItem("title-hit", "item-3")); });
        when(lexicalStore.searchByTags(anyString(), any(), any(), anyInt(), any()))
            .thenAnswer(inv -> { sleep(300); return List.of(hitWithItem("tag-hit", "item-4")); });

        SearchDomainService service = new SearchDomainService(lexicalStore, vectorStore, null, null, null, null, null);
        ReflectionTestUtils.setField(service, "parallelRecallEnabled", true);
        ReflectionTestUtils.setField(service, "recallTimeoutMs", 1500);
        ReflectionTestUtils.setField(service, "recallMaxPoolSize", 8);
        Method method = SearchDomainService.class.getDeclaredMethod("multiRecallInJava",
            String.class, String.class, List.class, List.class, String.class, int.class,
            Map.class, Map.class, SearchDomainService.SearchIntentPreset.class,
            double.class, double.class, double.class, double.class, double.class, double.class, String.class);
        method.setAccessible(true);

        long start = System.currentTimeMillis();
        List<SearchHitVO> hits = (List<SearchHitVO>) method.invoke(service,
            "query", "query", null, null, "hybrid", 20, null, null, null,
            0.50d, 0.35d, 0.15d, 0.10d, 0.05d, 0.05d, "weighted");
        long elapsed = System.currentTimeMillis() - start;

        assertTrue(elapsed < 800, "四路并行应接近单路 300ms，实际 " + elapsed + "ms");
        assertEquals(4, hits.size(), "四路命中都应进入融合结果");
        service.shutdownRecallExecutor();
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldSkipEntityRecallWhenFiltersOrExcludePresent() throws Exception {
        VectorStore vectorStore = mock(VectorStore.class);
        LexicalStore lexicalStore = mock(LexicalStore.class);
        PythonServiceGateway pythonGateway = mock(PythonServiceGateway.class);
        KnowledgeBaseRepository kbRepository = mock(KnowledgeBaseRepository.class);
        when(kbRepository.getConfigSnapshot(1L)).thenReturn("{\"enableGraph\":true}");
        when(vectorStore.vectorSearch(anyString(), any(), any(), anyInt(), any(), any(), any()))
            .thenReturn(List.of(hitWithItem("vector-hit", "item-1")));
        when(lexicalStore.searchByQuery(anyString(), any(), any(), anyInt(), any()))
            .thenReturn(List.of(hitWithItem("bm25-hit", "item-2")));
        when(lexicalStore.searchByTitle(anyString(), any(), any(), anyInt(), any()))
            .thenReturn(List.of(hitWithItem("title-hit", "item-3")));
        when(lexicalStore.searchByTags(anyString(), any(), any(), anyInt(), any()))
            .thenReturn(List.of(hitWithItem("tag-hit", "item-4")));

        SearchDomainService service = new SearchDomainService(
            lexicalStore, vectorStore, pythonGateway, null, kbRepository, null, null);
        ReflectionTestUtils.setField(service, "parallelRecallEnabled", false);
        Method method = SearchDomainService.class.getDeclaredMethod("multiRecallInJava",
            String.class, String.class, List.class, List.class, String.class, int.class,
            Map.class, Map.class, SearchDomainService.SearchIntentPreset.class,
            double.class, double.class, double.class, double.class, double.class, double.class, String.class);
        method.setAccessible(true);

        Map<String, Object> filters = Map.of("tags", List.of("cpu"));
        List<SearchHitVO> hits = (List<SearchHitVO>) method.invoke(service,
            "query", "query", List.of(1L), null, "hybrid", 20, filters, null, null,
            0.50d, 0.35d, 0.15d, 0.10d, 0.05d, 0.05d, "weighted");

        assertEquals(4, hits.size(), "向量/BM25/标题/标签四路仍按过滤条件召回");
        verify(pythonGateway, never()).graphEntitySearch(any(), any(), anyInt());
        verify(vectorStore).vectorSearch(eq("query"), any(), any(), anyInt(), eq(filters), eq(null), any());
        service.shutdownRecallExecutor();
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldRecallL2SubQueriesConcurrently() throws Exception {
        VectorStore vectorStore = mock(VectorStore.class);
        when(vectorStore.vectorSearch(anyString(), any(), any(), anyInt(), any(), any(), any()))
            .thenAnswer(inv -> {
                String subQuery = inv.getArgument(0);
                sleep(300);
                return List.of(hitWithItem("hit-" + subQuery, "item-" + subQuery));
            });

        SearchDomainService service = new SearchDomainService(
            null, vectorStore, null, null, mock(KnowledgeBaseRepository.class), null, null);
        ReflectionTestUtils.setField(service, "parallelRecallEnabled", true);
        ReflectionTestUtils.setField(service, "recallTimeoutMs", 1500);
        ReflectionTestUtils.setField(service, "l2RecallTimeoutMs", 3000);
        ReflectionTestUtils.setField(service, "recallMaxPoolSize", 8);
        ReflectionTestUtils.setField(service, "maxRoutingSubQueries", 3);

        SearchRequest request = new SearchRequest();
        request.setQuery("a 和 b 和 c");
        request.setKnowledgeBaseIds(List.of(1L));
        QueryRouteResolver.Decision decision = new QueryRouteResolver.Decision(
            QueryRouteResolver.Tier.L2, false, List.of(), java.util.Set.of(),
            List.of("sub1", "sub2", "sub3"), "test");
        Method method = SearchDomainService.class.getDeclaredMethod("expandByAgenticSubQueries",
            SearchRequest.class, List.class, QueryRouteResolver.Decision.class, String.class, int.class,
            SearchDomainService.SearchIntentPreset.class,
            double.class, double.class, double.class, double.class, double.class, double.class);
        method.setAccessible(true);

        long start = System.currentTimeMillis();
        List<SearchHitVO> hits = (List<SearchHitVO>) method.invoke(service,
            request, List.of(hit("baseline")), decision, "vector", 20, null,
            0.50d, 0.35d, 0.15d, 0.10d, 0.05d, 0.05d);
        long elapsed = System.currentTimeMillis() - start;

        assertTrue(elapsed < 800, "3 个子问题应并行执行，实际 " + elapsed + "ms");
        assertEquals(4, hits.size(), "基线与 3 个子问题命中都应进入 RRF 融合");
        assertTrue(hits.stream().anyMatch(h -> "hit-sub1".equals(h.getChunkId())));
        assertTrue(hits.stream().anyMatch(h -> "hit-sub2".equals(h.getChunkId())));
        assertTrue(hits.stream().anyMatch(h -> "hit-sub3".equals(h.getChunkId())));
        service.shutdownRecallExecutor();
    }

    @Test
    void shouldHonorCustomTimeoutInRunRecallTasks() {
        SearchDomainService service = newService(true, 1500);
        long start = System.currentTimeMillis();
        Map<String, List<SearchHitVO>> result = service.runRecallTasks(List.of(
            task("slow", () -> {
                sleep(1000);
                return List.of(hit("slow"));
            })), 200);
        long elapsed = System.currentTimeMillis() - start;

        assertTrue(elapsed < 700, "自定义超时应生效，实际 " + elapsed + "ms");
        assertTrue(result.get("slow").isEmpty());
        service.shutdownRecallExecutor();
    }

    private void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private SearchDomainService newService(boolean parallel, long timeoutMs) {
        SearchDomainService service = new SearchDomainService(null, null, null, null, null, null, null);
        ReflectionTestUtils.setField(service, "parallelRecallEnabled", parallel);
        ReflectionTestUtils.setField(service, "recallTimeoutMs", timeoutMs);
        ReflectionTestUtils.setField(service, "recallMaxPoolSize", 8);
        return service;
    }

    private SearchDomainService.RecallTask task(String key, Supplier<List<SearchHitVO>> supplier) {
        return new SearchDomainService.RecallTask(key, key, supplier);
    }

    private List<SearchHitVO> await(CountDownLatch latch, String chunkId) {
        latch.countDown();
        try {
            if (!latch.await(2, TimeUnit.SECONDS)) {
                return List.of();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        }
        return List.of(hit(chunkId));
    }

    private SearchHitVO hit(String chunkId) {
        return hitWithItem(chunkId, "item-1");
    }

    private SearchHitVO hitWithItem(String chunkId, String itemId) {
        SearchHitVO hit = new SearchHitVO();
        hit.setChunkId(chunkId);
        hit.setItemId(itemId);
        hit.setScore(0.9d);
        return hit;
    }
}
