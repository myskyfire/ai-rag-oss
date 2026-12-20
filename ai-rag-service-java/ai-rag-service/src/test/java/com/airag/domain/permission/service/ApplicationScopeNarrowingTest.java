package com.airag.domain.permission.service;

import com.airag.domain.identity.model.UnifiedIdentity;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Tag;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * N2 应用范围收窄越权回归测试。
 *
 * <p>核心防线：跨系统代人调用即便被映射为 admin，只要 JWT 声明了 kb: scope，
 * 检索白名单也必须收敛到应用声明范围——范围外 KB 必须拒（LEAK=0）。</p>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("N2 应用范围收窄")
@Tag("security-regression")
class ApplicationScopeNarrowingTest {

    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Mock
    private UnifiedIdentityProvider identityProvider;

    private SearchPermissionFilterService svc;
    private MockedStatic<PermissionHelper> permissionHelperMock;

    @BeforeEach
    void setUp() {
        svc = new SearchPermissionFilterService(knowledgeBaseRepository, identityProvider);
        permissionHelperMock = mockStatic(PermissionHelper.class);
    }

    @AfterEach
    void tearDown() {
        permissionHelperMock.close();
    }

    /** 构造一个跨系统 admin 身份（模拟历史 admin(0) 映射），带应用 KB 范围声明。 */
    private void crossSystemAdminWithScope(List<Long> allowedKbIds) {
        UnifiedIdentity identity = new UnifiedIdentity();
        identity.setCrossSystem(true);
        identity.setExternalSystemId("ai-ops");
        identity.setInternalUserRole("admin");
        identity.setScopeEnforcementEnabled(true);
        identity.setAllowedKbIds(allowedKbIds);
        permissionHelperMock.when(PermissionHelper::isAdmin).thenReturn(true);
        when(identityProvider.getCurrentIdentity()).thenReturn(identity);
    }

    @Test
    @DisplayName("未声明应用范围：管理员行为完全不变（向后兼容）")
    void noDeclaredScopeKeepsAdminBehavior() {
        permissionHelperMock.when(PermissionHelper::isAdmin).thenReturn(true);
        when(identityProvider.getCurrentIdentity()).thenReturn(new UnifiedIdentity());
        var filter = svc.buildSearchFilter();

        // 指定范围原样保留
        assertEquals(List.of(1L, 2L), svc.resolveAuthorizedKbIds(filter, List.of(1L, 2L)));
        // 未指定范围（null=全库）原样保留
        assertEquals(null, svc.resolveAuthorizedKbIds(filter, null));
    }

    @Test
    @DisplayName("跨系统 admin + 应用范围：全库请求收敛到声明 KB")
    void adminWholeLibraryNarrowedToAppScope() {
        crossSystemAdminWithScope(List.of(10L, 20L));
        var filter = svc.buildSearchFilter();

        // 管理员请求全库(null)，也必须收敛到应用声明的 [10,20]
        assertEquals(List.of(10L, 20L), svc.resolveAuthorizedKbIds(filter, null));
    }

    @Test
    @DisplayName("跨系统 admin + 应用范围：请求范围外的 KB 被剔除（越权防线）")
    void adminRequestedIdsOutsideScopeRejected() {
        crossSystemAdminWithScope(List.of(10L));
        var filter = svc.buildSearchFilter();

        // 请求 [10, 99]，99 在应用范围外 → 剔除
        assertEquals(List.of(10L), svc.resolveAuthorizedKbIds(filter, List.of(10L, 99L)));
    }

    @Test
    @DisplayName("跨系统 admin + 应用范围：交集为空返回哨兵，绝不退化全库")
    void adminIntersectionEmptyReturnsSentinel() {
        crossSystemAdminWithScope(List.of(10L));
        var filter = svc.buildSearchFilter();

        // 请求 [99] 与应用范围 [10] 无交集 → 哨兵 -1，不是空列表
        assertEquals(List.of(-1L), svc.resolveAuthorizedKbIds(filter, List.of(99L)));
    }

    @Test
    @DisplayName("应用声明空范围：全部拒绝（哨兵）")
    void emptyAppScopeDeniesAll() {
        crossSystemAdminWithScope(List.of());
        var filter = svc.buildSearchFilter();

        assertEquals(List.of(-1L), svc.resolveAuthorizedKbIds(filter, null));
        assertEquals(List.of(-1L), svc.resolveAuthorizedKbIds(filter, List.of(1L, 2L)));
    }
}
