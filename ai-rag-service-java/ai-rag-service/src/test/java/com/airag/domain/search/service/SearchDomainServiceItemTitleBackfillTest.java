package com.airag.domain.search.service;

import com.airag.domain.model.service.ModelDomainService;
import com.airag.domain.search.port.VectorStore;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.gateway.OpenSearchGateway;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证 Qdrant 向量通道历史点缺 item_title 时，结果出口能按 itemId 批量回填文档标题。
 */
class SearchDomainServiceItemTitleBackfillTest {

    private final KnowledgeItemRepository itemRepository = mock(KnowledgeItemRepository.class);

    private SearchDomainService service() {
        return new SearchDomainService(
                mock(OpenSearchGateway.class),
                mock(VectorStore.class),
                mock(PythonServiceGateway.class),
                itemRepository,
                mock(KnowledgeBaseRepository.class),
                mock(ModelDomainService.class),
                mock(ApiKeyResolver.class));
    }

    private static SearchHitVO hit(String itemId, String itemTitle) {
        SearchHitVO h = new SearchHitVO();
        h.setItemId(itemId);
        h.setItemTitle(itemTitle);
        return h;
    }

    private static KnowledgeItemEntity item(long id, String title) {
        KnowledgeItemEntity e = new KnowledgeItemEntity();
        e.setId(id);
        e.setTitle(title);
        return e;
    }

    @Test
    void shouldBackfillNullItemTitleFromRepository() {
        when(itemRepository.findByIds(any())).thenReturn(List.of(item(100L, "权限模型设计文档")));
        SearchHitVO h = hit("100", null);

        service().backfillItemTitles(List.of(h));

        assertEquals("权限模型设计文档", h.getItemTitle());
    }

    @Test
    void shouldNotOverwriteExistingItemTitle() {
        when(itemRepository.findByIds(any())).thenReturn(List.of(item(100L, "DB里的标题")));
        SearchHitVO h = hit("100", "ES通道已有标题");

        service().backfillItemTitles(List.of(h));

        assertEquals("ES通道已有标题", h.getItemTitle());
    }

    @Test
    void shouldSkipNonNumericItemIdWithoutError() {
        SearchHitVO h = hit("legacy-text-id", null);

        service().backfillItemTitles(List.of(h));

        assertNull(h.getItemTitle());
    }

    @Test
    void shouldKeepOriginalWhenRepositoryThrows() {
        when(itemRepository.findByIds(any())).thenThrow(new RuntimeException("db down"));
        SearchHitVO h = hit("100", null);

        service().backfillItemTitles(List.of(h));

        assertNull(h.getItemTitle());
    }
}
