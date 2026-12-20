package com.airag.domain.permission.service;

import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Tag;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@Tag("security-regression")
class SearchPermissionFilterServiceTest {

    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Test
    void shouldReturnUnrestrictedFilterForAdministratorWithoutQueryingKnowledgeBases() {
        try (MockedStatic<PermissionHelper> permissionHelper = mockStatic(PermissionHelper.class)) {
            permissionHelper.when(PermissionHelper::isAdmin).thenReturn(true);

            SearchPermissionFilterService.SearchPermissionFilter filter = service().buildSearchFilter();

            assertTrue(filter.isAdmin());
            assertNull(filter.getUserId());
            verify(knowledgeBaseRepository, never()).findMemberKbIdsForUser(org.mockito.ArgumentMatchers.any());
            verify(knowledgeBaseRepository, never()).findPublicKbIds();
            verify(knowledgeBaseRepository, never()).findOwnedKbIds(org.mockito.ArgumentMatchers.any());
            verify(knowledgeBaseRepository, never()).findSensitivedKbIds();
        }
    }

    @Test
    void shouldBuildMemberAndSensitivityFiltersForOrdinaryUser() {
        try (MockedStatic<PermissionHelper> permissionHelper = mockStatic(PermissionHelper.class)) {
            permissionHelper.when(PermissionHelper::isAdmin).thenReturn(false);
            permissionHelper.when(PermissionHelper::getCurrentUserId).thenReturn(42L);
            when(knowledgeBaseRepository.findMemberKbIdsForUser(42L)).thenReturn(List.of(101L, 102L));
            when(knowledgeBaseRepository.findPublicKbIds()).thenReturn(List.of(200L));
            when(knowledgeBaseRepository.findOwnedKbIds(42L)).thenReturn(List.of(300L));
            when(knowledgeBaseRepository.findSensitivedKbIds()).thenReturn(List.of(102L, 999L));

            SearchPermissionFilterService.SearchPermissionFilter filter = service().buildSearchFilter();

            assertFalse(filter.isAdmin());
            org.junit.jupiter.api.Assertions.assertEquals(42L, filter.getUserId());
            org.junit.jupiter.api.Assertions.assertEquals(List.of(101L, 102L), filter.getMemberKbIds());
            org.junit.jupiter.api.Assertions.assertEquals(List.of(200L), filter.getPublicKbIds());
            org.junit.jupiter.api.Assertions.assertEquals(List.of(300L), filter.getOwnedKbIds());
            org.junit.jupiter.api.Assertions.assertEquals(List.of(102L, 999L), filter.getSensitivityExcludedKbIds());
            verify(knowledgeBaseRepository).findMemberKbIdsForUser(42L);
            verify(knowledgeBaseRepository).findPublicKbIds();
            verify(knowledgeBaseRepository).findOwnedKbIds(42L);
            verify(knowledgeBaseRepository).findSensitivedKbIds();
        }
    }

    // ════════════ resolveAuthorizedKbIds：白名单断链修复回归 ════════════

    @Test
    void adminKeepsRequestedIdsIncludingNullForWholeLibrary() {
        try (MockedStatic<PermissionHelper> permissionHelper = mockStatic(PermissionHelper.class)) {
            permissionHelper.when(PermissionHelper::isAdmin).thenReturn(true);
            SearchPermissionFilterService svc = service();
            var filter = svc.buildSearchFilter();

            org.junit.jupiter.api.Assertions.assertEquals(List.of(1L, 2L),
                    svc.resolveAuthorizedKbIds(filter, List.of(1L, 2L)));
            assertNull(svc.resolveAuthorizedKbIds(filter, null));
        }
    }

    @Test
    void ordinaryUserRequestedIdsAreIntersectedWithVisibleWhitelist() {
        try (MockedStatic<PermissionHelper> permissionHelper = mockStatic(PermissionHelper.class)) {
            permissionHelper.when(PermissionHelper::isAdmin).thenReturn(false);
            permissionHelper.when(PermissionHelper::getCurrentUserId).thenReturn(42L);
            when(knowledgeBaseRepository.findMemberKbIdsForUser(42L)).thenReturn(List.of(101L, 102L));
            when(knowledgeBaseRepository.findPublicKbIds()).thenReturn(List.of(200L));
            when(knowledgeBaseRepository.findOwnedKbIds(42L)).thenReturn(List.of(300L));
            when(knowledgeBaseRepository.findSensitivedKbIds()).thenReturn(List.of(102L, 999L));
            SearchPermissionFilterService svc = service();
            var filter = svc.buildSearchFilter();

            // 101=member 可见；102=member 但 sensitive 被排除；200=public；300=owned；888=越权
            org.junit.jupiter.api.Assertions.assertEquals(
                    List.of(101L, 200L, 300L),
                    svc.resolveAuthorizedKbIds(filter, List.of(101L, 102L, 200L, 300L, 888L)));
        }
    }

    @Test
    void emptyRequestedIdsAreFilledWithVisibleWhitelistNotWholeLibrary() {
        try (MockedStatic<PermissionHelper> permissionHelper = mockStatic(PermissionHelper.class)) {
            permissionHelper.when(PermissionHelper::isAdmin).thenReturn(false);
            permissionHelper.when(PermissionHelper::getCurrentUserId).thenReturn(42L);
            when(knowledgeBaseRepository.findMemberKbIdsForUser(42L)).thenReturn(List.of(101L));
            when(knowledgeBaseRepository.findPublicKbIds()).thenReturn(List.of(200L));
            when(knowledgeBaseRepository.findOwnedKbIds(42L)).thenReturn(List.of(300L));
            when(knowledgeBaseRepository.findSensitivedKbIds()).thenReturn(List.of());
            SearchPermissionFilterService svc = service();
            var filter = svc.buildSearchFilter();

            // 不传 kbIds → 用可见白名单填充，而不是留空导致全库检索
            org.junit.jupiter.api.Assertions.assertEquals(
                    List.of(300L, 200L, 101L),
                    svc.resolveAuthorizedKbIds(filter, null));
        }
    }

    @Test
    void noVisibleKbReturnsSentinelNeverEmptyList() {
        try (MockedStatic<PermissionHelper> permissionHelper = mockStatic(PermissionHelper.class)) {
            permissionHelper.when(PermissionHelper::isAdmin).thenReturn(false);
            permissionHelper.when(PermissionHelper::getCurrentUserId).thenReturn(42L);
            when(knowledgeBaseRepository.findMemberKbIdsForUser(42L)).thenReturn(List.of());
            when(knowledgeBaseRepository.findPublicKbIds()).thenReturn(List.of());
            when(knowledgeBaseRepository.findOwnedKbIds(42L)).thenReturn(List.of());
            when(knowledgeBaseRepository.findSensitivedKbIds()).thenReturn(List.of());
            SearchPermissionFilterService svc = service();
            var filter = svc.buildSearchFilter();

            // 无可见库 → 必须是 -1 哨兵，不能是空列表（空列表会被下游当成全库）
            org.junit.jupiter.api.Assertions.assertEquals(
                    List.of(-1L), svc.resolveAuthorizedKbIds(filter, null));
            org.junit.jupiter.api.Assertions.assertEquals(
                    List.of(-1L), svc.resolveAuthorizedKbIds(filter, List.of(888L)));
        }
    }

    @Test
    void requestedIdsWithZeroIntersectionReturnSentinelNeverEmptyList() {
        // 安全回归：用户有可见库，但请求的 kbIds 全部不在白名单内（交集为空）。
        // 空列表会被下游 Qdrant/OpenSearch 当成"不过滤"退化为全库检索，造成越权泄露。
        // 必须返回 -1 哨兵，让下游按 kb_id=-1 过滤自然返回空结果。
        try (MockedStatic<PermissionHelper> permissionHelper = mockStatic(PermissionHelper.class)) {
            permissionHelper.when(PermissionHelper::isAdmin).thenReturn(false);
            permissionHelper.when(PermissionHelper::getCurrentUserId).thenReturn(42L);
            when(knowledgeBaseRepository.findMemberKbIdsForUser(42L)).thenReturn(List.of(101L));
            when(knowledgeBaseRepository.findPublicKbIds()).thenReturn(List.of());
            when(knowledgeBaseRepository.findOwnedKbIds(42L)).thenReturn(List.of());
            when(knowledgeBaseRepository.findSensitivedKbIds()).thenReturn(List.of());
            SearchPermissionFilterService svc = service();
            var filter = svc.buildSearchFilter();

            // 请求单个越权 kbId → 交集为空 → 必须哨兵，而非空列表
            org.junit.jupiter.api.Assertions.assertEquals(
                    List.of(-1L), svc.resolveAuthorizedKbIds(filter, List.of(888L)));
            // 请求多个越权 kbId，部分命中时仍保留命中项（不误伤正常交集）
            org.junit.jupiter.api.Assertions.assertEquals(
                    List.of(101L), svc.resolveAuthorizedKbIds(filter, List.of(888L, 101L, 999L)));
        }
    }

    private SearchPermissionFilterService service() {
        return new SearchPermissionFilterService(knowledgeBaseRepository);
    }
}
