package com.airag.application.item;

import com.airag.domain.permission.service.SearchPermissionFilterService;
import com.airag.domain.permission.service.SearchPermissionFilterService.SearchPermissionFilter;
import com.airag.infrastructure.entity.FaqEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.FaqRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class KnowledgeExportUseCaseTest {

    private KnowledgeItemRepository itemRepository;
    private FaqRepository faqRepository;
    private SearchPermissionFilterService permissionFilterService;
    private KnowledgeExportUseCase useCase;

    private SearchPermissionFilter adminFilter() {
        SearchPermissionFilter f = new SearchPermissionFilter();
        f.setAdmin(true);
        return f;
    }

    @BeforeEach
    void setUp() {
        itemRepository = mock(KnowledgeItemRepository.class);
        faqRepository = mock(FaqRepository.class);
        permissionFilterService = mock(SearchPermissionFilterService.class);
        useCase = new KnowledgeExportUseCase(itemRepository, faqRepository, permissionFilterService);
        ReflectionTestUtils.setField(useCase, "maxRows", 10000);
        when(permissionFilterService.buildSearchFilter()).thenReturn(adminFilter());
    }

    private KnowledgeItemEntity item(long id, String title) {
        KnowledgeItemEntity e = new KnowledgeItemEntity();
        e.setId(id);
        e.setKbId(1L);
        e.setTitle(title);
        e.setStatus("active");
        e.setReviewStatus("published");
        return e;
    }

    @Test
    @DisplayName("JSON 导出：结构化字段、跳过已删除")
    void exportJson() {
        KnowledgeItemEntity deleted = item(2L, "deleted");
        deleted.setIsDeleted(1);
        when(itemRepository.findItemsByKbId(1L)).thenReturn(List.of(item(1L, "文档一"), deleted));
        KnowledgeExportUseCase.ExportResult r = useCase.export(1L, "item", "json");
        assertTrue(r.content().contains("文档一"));
        assertFalse(r.content().contains("deleted"));
        assertEquals("application/json;charset=UTF-8", r.mimeType());
        assertTrue(r.fileName().endsWith(".json"));
    }

    @Test
    @DisplayName("CSV 导出：含表头且转义逗号/引号/换行")
    void exportCsv() {
        FaqEntity faq = new FaqEntity();
        faq.setId(10L);
        faq.setKbId(1L);
        faq.setQuestion("如何处理,退款\"问题\"?\n第二行");
        faq.setAnswer("标准答案");
        when(faqRepository.listByKbId(1L, null, null)).thenReturn(List.of(faq));
        KnowledgeExportUseCase.ExportResult r = useCase.export(1L, "faq", "csv");
        assertTrue(r.content().startsWith("id,kbId,question"));
        assertTrue(r.content().contains("\"如何处理,退款\"\"问题\"\"?\n第二行\""));
        assertEquals("text/csv;charset=UTF-8", r.mimeType());
    }

    @Test
    @DisplayName("非法 category / format 抛业务异常")
    void invalidParams() {
        assertThrows(RuntimeException.class, () -> useCase.export(1L, "weird", "json"));
        assertThrows(RuntimeException.class, () -> useCase.export(1L, "item", "xml"));
    }

    @Test
    @DisplayName("行数上限截断")
    void truncateToMaxRows() {
        ReflectionTestUtils.setField(useCase, "maxRows", 2);
        when(itemRepository.findItemsByKbId(1L)).thenReturn(List.of(
            item(1L, "A"), item(2L, "B"), item(3L, "C")));
        KnowledgeExportUseCase.ExportResult r = useCase.export(1L, "item", "json");
        assertTrue(r.content().contains("\"A\""));
        assertTrue(r.content().contains("\"B\""));
        assertFalse(r.content().contains("\"C\""));
    }
}
