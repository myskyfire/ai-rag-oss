package com.airag.application.permission;

import com.airag.infrastructure.entity.KbAclRuleEntity;
import com.airag.infrastructure.repository.KbAclRuleRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * B10：授权复核清单导出测试。
 */
class AclReviewExportUseCaseTest {

    private final KbAclRuleRepository repo = mock(KbAclRuleRepository.class);
    private final AclReviewExportUseCase useCase = new AclReviewExportUseCase(repo);

    private KbAclRuleEntity rule(long id, LocalDateTime createdAt) {
        KbAclRuleEntity e = new KbAclRuleEntity();
        e.setId(id);
        e.setResourceType("kb");
        e.setResourceId(1L);
        e.setSubjectType("user");
        e.setSubjectId(100L);
        e.setEffectType("allow");
        e.setPermissionType("read");
        e.setCreatedAt(createdAt);
        return e;
    }

    @Test
    void 标记长期未复核与正常授权() {
        ReflectionTestUtils.setField(useCase, "staleDays", 180L);
        when(repo.selectAll()).thenReturn(List.of(
                rule(1L, LocalDateTime.now().minusDays(200)),  // stale
                rule(2L, LocalDateTime.now().minusDays(10))     // fresh
        ));

        AclReviewExportUseCase.ReviewReport r = useCase.export();

        assertEquals(2, r.total());
        assertEquals(1, r.staleCount());
        assertTrue((Boolean) r.items().get(0).get("staleReview"));
        assertFalse((Boolean) r.items().get(1).get("staleReview"));
    }

    @Test
    void 空清单正常返回() {
        ReflectionTestUtils.setField(useCase, "staleDays", 180L);
        when(repo.selectAll()).thenReturn(List.of());
        AclReviewExportUseCase.ReviewReport r = useCase.export();
        assertEquals(0, r.total());
        assertEquals(0, r.staleCount());
        assertTrue(r.items().isEmpty());
    }
}
