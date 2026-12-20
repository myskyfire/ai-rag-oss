package com.airag.domain.permission.service;

import com.airag.common.exception.BizException;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.KbAclRuleEntity;
import com.airag.infrastructure.repository.KbAclRuleRepository;
import java.util.ArrayList;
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
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * PermissionCheckService 单元测试。
 *
 * <p>覆盖设计文档 §10 权限判定优先级的 7 步链路：
 * 超管 → deny ACL → allow ACL → visibility_scope 兜底。</p>
 *
 * <p>说明：原版测试因 {@link PermissionHelper} 静态方法依赖 Sa-Token 上下文被整体注释；
 * 本版使用 {@link MockedStatic} 模拟静态身份，脱离 Web 环境运行。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("权限检查服务单元测试")
@Tag("security-regression")
class PermissionCheckServiceTest {

    @Mock
    private KbAclRuleRepository kbAclRuleRepository;

    @Mock
    private UnifiedIdentityProvider unifiedIdentityProvider;

    private PermissionCheckService permissionCheckService;

    private MockedStatic<PermissionHelper> permissionHelperMock;

    /** 当前用户身份（默认：普通用户 10，团队 100）。 */
    private Long currentUserId = 10L;
    private Long currentTeamId = 100L;
    private boolean admin = false;

    @BeforeEach
    void setUp() {
        permissionCheckService = new PermissionCheckService(kbAclRuleRepository, unifiedIdentityProvider);
        permissionHelperMock = mockStatic(PermissionHelper.class);
        permissionHelperMock.when(PermissionHelper::isAdmin).thenAnswer(inv -> admin);
        permissionHelperMock.when(PermissionHelper::getCurrentUserId).thenAnswer(inv -> currentUserId);
        permissionHelperMock.when(PermissionHelper::getCurrentUserTeamId).thenAnswer(inv -> currentTeamId);
        when(unifiedIdentityProvider.getCurrentUserId()).thenAnswer(inv -> currentUserId);
        // 默认无 ACL 规则
        when(kbAclRuleRepository.selectByResource(anyString(), anyLong()))
            .thenReturn(new ArrayList<>());
    }

    @AfterEach
    void tearDown() {
        permissionHelperMock.close();
    }

    private KbAclRuleEntity rule(String effectType, String subjectType, Long subjectId) {
        KbAclRuleEntity rule = new KbAclRuleEntity();
        rule.setResourceType("kb");
        rule.setResourceId(1L);
        rule.setSubjectType(subjectType);
        rule.setSubjectId(subjectId);
        rule.setEffectType(effectType);
        rule.setPermissionType("read");
        return rule;
    }

    // ── 第 1 步：超级管理员 ──

    @Test
    @DisplayName("超级管理员无视一切规则全量访问")
    void adminShouldBypassAllRules() {
        admin = true;
        // 即使存在针对该用户的 deny 规则，超管仍可访问
        when(kbAclRuleRepository.selectByResource(anyString(), anyLong()))
            .thenReturn(List.of(rule("deny", "user", 10L)));

        assertTrue(permissionCheckService.canAccess("kb", 1L, "private", 999L, 888L));
    }

    // ── 第 2 步：显式拒绝优先 ──

    @Test
    @DisplayName("deny 规则优先于一切（同资源 allow 也存在时仍拒绝）")
    void denyRuleShouldWinOverAllowRule() {
        when(kbAclRuleRepository.selectByResource(anyString(), anyLong()))
            .thenReturn(List.of(rule("allow", "user", 10L), rule("deny", "user", 10L)));

        assertFalse(permissionCheckService.canAccess("kb", 1L, "public", 100L, 10L));
    }

    @Test
    @DisplayName("deny 规则按 user 主体命中当前用户")
    void denyRuleShouldMatchUserSubject() {
        when(kbAclRuleRepository.selectByResource(anyString(), anyLong()))
            .thenReturn(List.of(rule("deny", "user", 10L)));

        assertFalse(permissionCheckService.canAccess("kb", 1L, "public", 100L, 10L));
    }

    @Test
    @DisplayName("deny 规则按 team 主体命中当前团队")
    void denyRuleShouldMatchTeamSubject() {
        when(kbAclRuleRepository.selectByResource(anyString(), anyLong()))
            .thenReturn(List.of(rule("deny", "team", 100L)));

        assertFalse(permissionCheckService.canAccess("kb", 1L, "team", 100L, 10L));
    }

    @Test
    @DisplayName("deny 规则不适用于其他用户时应放行到后续判定")
    void denyRuleForOtherUserShouldNotApply() {
        when(kbAclRuleRepository.selectByResource(anyString(), anyLong()))
            .thenReturn(List.of(rule("deny", "user", 999L)));

        assertTrue(permissionCheckService.canAccess("kb", 1L, "public", 100L, 10L));
    }

    // ── 第 3 步：显式允许 ──

    @Test
    @DisplayName("allow 规则可放行 visibility_scope 之外的访问")
    void allowRuleShouldGrantAccessBeyondVisibilityScope() {
        // 资源 private 且不属于当前用户，但存在 allow 规则
        when(kbAclRuleRepository.selectByResource(anyString(), anyLong()))
            .thenReturn(List.of(rule("allow", "user", 10L)));

        assertTrue(permissionCheckService.canAccess("kb", 1L, "private", 100L, 888L));
    }

    @Test
    @DisplayName("一期 role 主体 ACL 不生效（设计预留）")
    void roleSubjectShouldNotApplyInPhase1() {
        when(kbAclRuleRepository.selectByResource(anyString(), anyLong()))
            .thenReturn(List.of(rule("allow", "role", 1L)));

        // role 规则不适用 → 回落 visibility_scope=public → 允许
        assertTrue(permissionCheckService.canAccess("kb", 1L, "public", 100L, 10L));
    }

    // ── 第 4 步：visibility_scope 兜底 ──

    @Test
    @DisplayName("public 资源任何已认证用户可访问")
    void publicScopeShouldBeAccessible() {
        assertTrue(permissionCheckService.canAccess("kb", 1L, "public", 999L, 888L));
    }

    @Test
    @DisplayName("team 资源同团队用户可访问")
    void teamScopeShouldAllowSameTeam() {
        assertTrue(permissionCheckService.canAccess("kb", 1L, "team", 100L, 888L));
    }

    @Test
    @DisplayName("team 资源异团队用户不可访问")
    void teamScopeShouldDenyOtherTeam() {
        assertFalse(permissionCheckService.canAccess("kb", 1L, "team", 999L, 888L));
    }

    @Test
    @DisplayName("team 资源在用户无团队信息时不可访问")
    void teamScopeShouldDenyWhenTeamUnknown() {
        currentTeamId = null;
        assertFalse(permissionCheckService.canAccess("kb", 1L, "team", 100L, 888L));
    }

    @Test
    @DisplayName("project 资源一期按 team 判定")
    void projectScopeShouldFallBackToTeam() {
        assertTrue(permissionCheckService.canAccess("kb", 1L, "project", 100L, 888L));
        assertFalse(permissionCheckService.canAccess("kb", 1L, "project", 999L, 888L));
    }

    @Test
    @DisplayName("private 资源仅 owner 可访问")
    void privateScopeShouldAllowOwnerOnly() {
        assertTrue(permissionCheckService.canAccess("kb", 1L, "private", 100L, 10L));
        assertFalse(permissionCheckService.canAccess("kb", 1L, "private", 100L, 888L));
    }

    @Test
    @DisplayName("private 资源在无法识别当前用户时拒绝访问")
    void privateScopeShouldDenyWhenUserUnknown() {
        currentUserId = null;
        when(unifiedIdentityProvider.getCurrentUserId()).thenReturn(null);
        // StpUtil 无会话时 getCurrentUserId 返回 null
        assertFalse(permissionCheckService.canAccess("kb", 1L, "private", 100L, 10L));
    }

    @Test
    @DisplayName("custom 范围无匹配 ACL 时拒绝（fail-closed）")
    void customScopeShouldDenyWithoutMatchingAcl() {
        when(kbAclRuleRepository.selectByResource(anyString(), anyLong()))
            .thenReturn(List.of(rule("allow", "user", 999L)));

        assertFalse(permissionCheckService.canAccess("kb", 1L, "custom", 100L, 888L));
    }

    // ── requireAccess 异常路径 ──

    @Test
    @DisplayName("requireAccess 无权时应抛出 FORBIDDEN")
    void requireAccessShouldThrowWhenDenied() {
        when(kbAclRuleRepository.selectByResource(anyString(), anyLong()))
            .thenReturn(List.of(rule("deny", "user", 10L)));

        BizException ex = assertThrows(BizException.class,
            () -> permissionCheckService.requireAccess("kb", 1L, "public", 100L, 10L));
        assertTrue(ex.getMessage().contains("无权访问"));
    }

    @Test
    @DisplayName("requireAccess 有权时不抛异常")
    void requireAccessShouldPassWhenAllowed() {
        permissionCheckService.requireAccess("kb", 1L, "public", 100L, 10L);
    }

    // ── 批量显式 deny 判定（检索召回后 item 级过滤）──

    @Test
    @DisplayName("resolveExplicitlyDenied: 用户级 deny 命中当前用户")
    void resolveDeniedUserRule() {
        when(kbAclRuleRepository.selectByResourceIds(anyString(), any()))
            .thenReturn(List.of(rule("deny", "user", 10L)));
        java.util.Set<Long> denied = permissionCheckService.resolveExplicitlyDenied("item", List.of(1L, 2L));
        assertTrue(denied.contains(1L), "rule resourceId 默认 1L，故资源 1 被拒");
        assertFalse(denied.contains(2L));
    }

    @Test
    @DisplayName("resolveExplicitlyDenied: 团队级 deny + deny 优先于 allow")
    void resolveDeniedTeamRuleWinsOverAllow() {
        KbAclRuleEntity deny = rule("deny", "team", 100L);
        deny.setResourceId(2L);
        KbAclRuleEntity allow = rule("allow", "user", 10L);
        allow.setResourceId(2L);
        when(kbAclRuleRepository.selectByResourceIds(anyString(), any()))
            .thenReturn(List.of(allow, deny));

        java.util.Set<Long> denied = permissionCheckService.resolveExplicitlyDenied("item", List.of(1L, 2L, 3L));
        assertTrue(denied.contains(2L), "deny 优先，资源 2 应被拒");
        assertFalse(denied.contains(1L));
        assertFalse(denied.contains(3L));
    }

    @Test
    @DisplayName("resolveExplicitlyDenied: 管理员不受 ACL 限制")
    void resolveDeniedAdminBypass() {
        admin = true;
        when(kbAclRuleRepository.selectByResourceIds(anyString(), any()))
            .thenReturn(List.of(rule("deny", "user", 10L)));
        java.util.Set<Long> denied = permissionCheckService.resolveExplicitlyDenied("item", List.of(1L));
        assertTrue(denied.isEmpty());
    }
}
