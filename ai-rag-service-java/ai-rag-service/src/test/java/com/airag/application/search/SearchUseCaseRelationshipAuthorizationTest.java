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
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SearchUseCaseRelationshipAuthorizationTest {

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

    private SearchUseCase searchUseCase;

    @BeforeEach
    void setUp() {
        // 缓存默认关闭：本类验证的是权限与高亮行为，必须与原链路完全一致
        SearchCacheProperties cacheProperties = new SearchCacheProperties();
        cacheProperties.setEnabled(false);
        searchUseCase = new SearchUseCase(
                searchDomainService,
                queryLogRepository,
                knowledgeBaseRepository,
                knowledgeItemRepository,
                permissionFilterService,
                cacheProperties,
                new SearchCacheEligibility(cacheProperties),
                new SearchCacheKeyBuilder(),
                new SearchParamsSnapshot(),
                cacheGateway,
                aclVersionService,
                // 状态过滤默认关闭（rag.search.filter-item-status=false）
                new SearchItemStatusFilter(knowledgeItemRepository));
    }

    @Test
    void shouldBypassSensitivityFilteringForAdministrator() {
        SearchRequest request = requestWithIds("行政制度");
        request.setKnowledgeBaseIds(List.of(101L, 202L));

        SearchPermissionFilter filter = new SearchPermissionFilter();
        filter.setAdmin(true);
        filter.setSensitivityExcludedKbIds(List.of(202L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(filter);
        when(searchDomainService.search(request))
                .thenReturn(new SearchResponse(request.getQuery(), 0, List.of()));

        searchUseCase.search(request);

        assertEquals(List.of(101L, 202L), request.getKnowledgeBaseIds());
        verify(searchDomainService).search(request);
    }

    @Test
    void shouldPopulateMissingHighlightsAndSnippetLengthWithoutOverwritingExistingHighlights() {
        SearchRequest request = requestWithIds("积分 PRD，依赖");
        SearchPermissionFilter filter = new SearchPermissionFilter();
        filter.setAdmin(true);
        when(permissionFilterService.buildSearchFilter()).thenReturn(filter);

        SearchHitVO missingHighlights = new SearchHitVO("item-1", "标题", "正文内容", 0.9d);
        missingHighlights.setSnippetLength(null);
        SearchHitVO existingHighlights = new SearchHitVO("item-2", "标题2", "另一段正文", 0.8d);
        existingHighlights.setHighlights(List.of("已有高亮"));
        existingHighlights.setSnippetLength(null);
        SearchResponse response = new SearchResponse(request.getQuery(), 2,
                List.of(missingHighlights, existingHighlights));
        when(searchDomainService.search(request)).thenReturn(response);

        SearchResponse actual = searchUseCase.search(request);

        assertSame(response, actual);
        assertEquals(List.of("积分", "PRD", "依赖"), missingHighlights.getHighlights());
        assertEquals(List.of("已有高亮"), existingHighlights.getHighlights());
        assertEquals("正文内容".length(), missingHighlights.getSnippetLength());
        assertEquals("另一段正文".length(), existingHighlights.getSnippetLength());
    }

    @Test
    void shouldReturnSearchResponseWhenQueryLogPersistenceFails() {
        SearchRequest request = requestWithIds("故障排查");
        SearchPermissionFilter filter = new SearchPermissionFilter();
        filter.setAdmin(true);
        when(permissionFilterService.buildSearchFilter()).thenReturn(filter);
        SearchResponse expected = new SearchResponse(request.getQuery(), 0, List.of());
        when(searchDomainService.search(request)).thenReturn(expected);
        doThrow(new RuntimeException("database unavailable"))
                .when(queryLogRepository).save(any());

        SearchResponse actual = searchUseCase.search(request);

        assertSame(expected, actual);
        verify(queryLogRepository).save(any());
    }

    private SearchRequest requestWithIds(String query) {
        SearchRequest request = new SearchRequest();
        request.setQuery(query);
        request.setKnowledgeBaseIds(List.of(101L));
        return request;
    }

    @Test
    void shouldResolveCodesAndFilterSensitiveKnowledgeBasesBeforeDomainSearch() {
        SearchRequest request = new SearchRequest();
        request.setQuery("积分 PRD 依赖关系");
        request.setKnowledgeBaseIds(List.of(999L));
        request.setKnowledgeBaseCodes(List.of("test_neo", "restricted-kb"));

        SearchPermissionFilter filter = new SearchPermissionFilter();
        filter.setAdmin(false);
        filter.setSensitivityExcludedKbIds(List.of(202L));
        when(knowledgeBaseRepository.findIdsByCodes(List.of("test_neo", "restricted-kb")))
                .thenReturn(List.of(101L, 202L));
        when(permissionFilterService.buildSearchFilter()).thenReturn(filter);
        // v1.2：敏感过滤已收敛为授权白名单交集 —— 202L 是敏感库，被剔除
        when(permissionFilterService.resolveAuthorizedKbIds(filter, List.of(101L, 202L)))
                .thenReturn(List.of(101L));
        when(searchDomainService.search(any(SearchRequest.class)))
                .thenReturn(new SearchResponse(request.getQuery(), 0, List.of()));

        searchUseCase.search(request);

        ArgumentCaptor<SearchRequest> requestCaptor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(searchDomainService).search(requestCaptor.capture());
        assertEquals(List.of(101L), requestCaptor.getValue().getKnowledgeBaseIds());

        InOrder ordered = inOrder(knowledgeBaseRepository, permissionFilterService, searchDomainService);
        ordered.verify(knowledgeBaseRepository).findIdsByCodes(List.of("test_neo", "restricted-kb"));
        ordered.verify(permissionFilterService).buildSearchFilter();
        ordered.verify(permissionFilterService).resolveAuthorizedKbIds(filter, List.of(101L, 202L));
        ordered.verify(searchDomainService).search(request);
    }
}
