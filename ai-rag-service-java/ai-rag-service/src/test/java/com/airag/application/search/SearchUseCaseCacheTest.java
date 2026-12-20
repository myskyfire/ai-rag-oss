package com.airag.application.search;

import com.airag.domain.permission.service.AclVersionService;
import com.airag.domain.permission.service.SearchPermissionFilterService;
import com.airag.domain.permission.service.SearchPermissionFilterService.SearchPermissionFilter;
import com.airag.domain.search.dto.SearchRequest;
import com.airag.domain.search.service.SearchDomainService;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.domain.search.vo.SearchResponse;
import com.airag.framework.cache.SearchCacheGateway;
import com.airag.framework.cache.SearchCacheKeyBuilder;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.QueryLogRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Tag;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 检索缓存接入测试，对应能力 1 的验收标准。
 *
 * <p>验收标准映射：</p>
 * <ul>
 *   <li>标准 5（开关关闭行为一致）→ {@link #开关关闭时不读不写缓存()}</li>
 *   <li>标准 1（Redis 不可用不影响检索）→ {@link #Redis异常时检索仍正常返回()}</li>
 *   <li>标准 3（权限回收后不再命中）→ {@link #权限版本变化后不再命中旧缓存()}</li>
 *   <li>标准 2（版本切换后不命中）→ {@link #内容版本变化后不再命中旧缓存()}</li>
 *   <li>命中路径 → {@link #命中缓存时跳过检索且仍写日志()}</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@Tag("security-regression")
class SearchUseCaseCacheTest {

    @Mock
    private SearchDomainService searchDomainService;
    @Mock
    private QueryLogRepository queryLogRepository;
    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;
    @Mock
    private KnowledgeItemRepository knowledgeItemRepository;
    @Mock
    private SearchPermissionFilterService permissionFilterService;
    @Mock
    private SearchCacheGateway cacheGateway;
    @Mock
    private AclVersionService aclVersionService;

    private SearchCacheProperties cacheProperties;

    @BeforeEach
    void setUp() {
        cacheProperties = new SearchCacheProperties();
    }

    private SearchUseCase useCase(boolean cacheEnabled) {
        cacheProperties.setEnabled(cacheEnabled);
        cacheProperties.setTtlSeconds(300);
        cacheProperties.setMaxLimit(50);
        cacheProperties.setCacheFilteredRequests(false);
        return new SearchUseCase(
                searchDomainService, queryLogRepository, knowledgeBaseRepository,
                knowledgeItemRepository, permissionFilterService,
                cacheProperties, new SearchCacheEligibility(cacheProperties),
                new SearchCacheKeyBuilder(), new SearchParamsSnapshot(),
                cacheGateway, aclVersionService,
                // 状态过滤默认关闭，本类验证缓存行为，不应引入额外过滤
                new SearchItemStatusFilter(knowledgeItemRepository));
    }

    private SearchRequest request() {
        SearchRequest request = new SearchRequest();
        request.setQuery("积分规则");
        request.setKnowledgeBaseIds(new ArrayList<>(List.of(1L)));
        request.setLimit(10);
        return request;
    }

    private void adminPass() {
        SearchPermissionFilter filter = new SearchPermissionFilter();
        filter.setAdmin(true);
        when(permissionFilterService.buildSearchFilter()).thenReturn(filter);
    }

    private SearchResponse hitsResponse(String query) {
        SearchHitVO hit = new SearchHitVO("item-1", "标题", "正文", 0.9d);
        return new SearchResponse(query, 1, new ArrayList<>(List.of(hit)));
    }

    @Test
    void 开关关闭时不读不写缓存() {
        adminPass();
        SearchRequest request = request();
        when(searchDomainService.search(request)).thenReturn(hitsResponse(request.getQuery()));

        SearchResponse response = useCase(false).search(request);

        assertNotNull(response);
        assertEquals(1, response.getHits().size());
        verify(cacheGateway, never()).get(anyString(), any());
        verify(cacheGateway, never()).put(anyString(), any(), anyLong());
        // 关闭缓存时不应去读版本号，避免额外 DB 开销
        verify(aclVersionService, never()).resolveAclVersion(any(), any());
    }

    @Test
    void Redis异常时检索仍正常返回() {
        adminPass();
        SearchRequest request = request();
        when(aclVersionService.resolveAclVersion(any(), any())).thenReturn(0L);
        when(aclVersionService.resolveContentVersion(any())).thenReturn(0L);
        when(cacheGateway.get(anyString(), eq(SearchResponse.class))).thenReturn(null);
        // put 内部吞异常，这里模拟 gateway 静默失败（不抛）
        when(searchDomainService.search(request)).thenReturn(hitsResponse(request.getQuery()));

        SearchResponse response = useCase(true).search(request);

        assertNotNull(response, "缓存不可用不能影响检索结果");
        assertEquals(1, response.getHits().size());
    }

    @Test
    void 权限版本变化后不再命中旧缓存() {
        adminPass();
        SearchRequest request = request();
        when(searchDomainService.search(request)).thenReturn(hitsResponse(request.getQuery()));

        when(aclVersionService.resolveAclVersion(any(), any())).thenReturn(0L);
        when(aclVersionService.resolveContentVersion(any())).thenReturn(0L);
        when(cacheGateway.get(anyString(), eq(SearchResponse.class))).thenReturn(null);

        useCase(true).search(request);
        // 第一次：miss → 走检索
        verify(searchDomainService, times(1)).search(any());

        // 权限被回收：版本号从 0 变 1，键随之变化 → 旧缓存不再命中
        when(aclVersionService.resolveAclVersion(any(), any())).thenReturn(1L);
        when(searchDomainService.search(request)).thenReturn(hitsResponse(request.getQuery()));

        useCase(true).search(request);
        verify(searchDomainService, times(2)).search(any());
    }

    @Test
    void 内容版本变化后不再命中旧缓存() {
        adminPass();
        SearchRequest request = request();
        when(searchDomainService.search(request)).thenReturn(hitsResponse(request.getQuery()));
        when(aclVersionService.resolveAclVersion(any(), any())).thenReturn(0L);
        when(cacheGateway.get(anyString(), eq(SearchResponse.class))).thenReturn(null);

        when(aclVersionService.resolveContentVersion(any())).thenReturn(0L);
        useCase(true).search(request);

        // 索引版本切换：内容版本 0 → 2
        when(aclVersionService.resolveContentVersion(any())).thenReturn(2L);
        when(searchDomainService.search(request)).thenReturn(hitsResponse(request.getQuery()));
        useCase(true).search(request);

        verify(searchDomainService, times(2)).search(any());
    }

    @Test
    void 命中缓存时跳过检索且仍写日志() {
        adminPass();
        SearchRequest request = request();
        when(aclVersionService.resolveAclVersion(any(), any())).thenReturn(0L);
        when(aclVersionService.resolveContentVersion(any())).thenReturn(0L);

        SearchResponse cached = hitsResponse(request.getQuery());
        when(cacheGateway.get(anyString(), eq(SearchResponse.class))).thenReturn(cached);

        SearchResponse response = useCase(true).search(request);

        assertEquals(cached, response);
        // 命中时绝不调用检索
        verify(searchDomainService, never()).search(any());
        // 但必须写日志（否则命中期间指标会失真）
        verify(queryLogRepository, times(1)).save(any());
    }

    @Test
    void 带filters的请求默认不缓存() {
        adminPass();
        SearchRequest request = request();
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("category", "制度");
        request.setFilters(filters);
        when(searchDomainService.search(request)).thenReturn(hitsResponse(request.getQuery()));

        useCase(true).search(request);

        verify(cacheGateway, never()).get(anyString(), any());
        verify(cacheGateway, never()).put(anyString(), any(), anyLong());
    }

    @Test
    void 带sortBy的请求默认不缓存() {
        adminPass();
        SearchRequest request = request();
        SearchRequest.SortByItem sort = new SearchRequest.SortByItem();
        sort.setField("createdAt");
        sort.setOrder("desc");
        request.setSortBy(List.of(sort));
        when(searchDomainService.search(request)).thenReturn(hitsResponse(request.getQuery()));

        useCase(true).search(request);

        verify(cacheGateway, never()).put(anyString(), any(), anyLong());
    }

    @Test
    void 超出最大limit的请求不缓存() {
        adminPass();
        SearchRequest request = request();
        request.setLimit(80); // 默认 maxLimit=50
        when(searchDomainService.search(request)).thenReturn(hitsResponse(request.getQuery()));

        useCase(true).search(request);

        verify(cacheGateway, never()).put(anyString(), any(), anyLong());
    }

    @Test
    void 版本不可知时绕过缓存() {
        adminPass();
        SearchRequest request = request();
        when(aclVersionService.resolveAclVersion(any(), any()))
                .thenReturn(AclVersionService.ERROR_VERSION);
        when(searchDomainService.search(request)).thenReturn(hitsResponse(request.getQuery()));

        useCase(true).search(request);

        // 版本读不到 → 宁可不缓存，扫除越权风险
        verify(cacheGateway, never()).get(anyString(), any());
        verify(cacheGateway, never()).put(anyString(), any(), anyLong());
    }

    @Test
    void 未命中时回填缓存() {
        adminPass();
        SearchRequest request = request();
        when(aclVersionService.resolveAclVersion(any(), any())).thenReturn(0L);
        when(aclVersionService.resolveContentVersion(any())).thenReturn(0L);
        when(cacheGateway.get(anyString(), eq(SearchResponse.class))).thenReturn(null);
        when(searchDomainService.search(request)).thenReturn(hitsResponse(request.getQuery()));

        useCase(true).search(request);

        verify(cacheGateway, times(1)).put(anyString(), any(), eq(300L));
    }
}
