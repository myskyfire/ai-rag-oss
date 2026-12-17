package com.airag.domain.review;

import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.domain.enums.MemberRole;
import com.airag.domain.team.service.TeamAuthorizationService;
import com.airag.infrastructure.entity.TeamEntity;
import com.airag.infrastructure.entity.TeamMemberEntity;
import com.airag.infrastructure.repository.TeamRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 团队审批策略单测：默认开、管理员豁免、成员待审、fail-closed。
 */
class TeamReviewPolicyServiceTest {

    private TeamRepository teamRepository;
    private TeamAuthorizationService authorizationService;
    private CurrentIdentityProvider identityProvider;
    private TeamReviewPolicyService service;

    @BeforeEach
    void setUp() {
        teamRepository = mock(TeamRepository.class);
        authorizationService = mock(TeamAuthorizationService.class);
        identityProvider = mock(CurrentIdentityProvider.class);
        service = new TeamReviewPolicyService(teamRepository, authorizationService, identityProvider);
    }

    private TeamEntity team(String settings) {
        TeamEntity t = new TeamEntity();
        t.setId(1L);
        t.setSettings(settings);
        return t;
    }

    @Test
    @DisplayName("settings 为 null 时审批默认开启")
    void defaultReviewRequiredWhenNoSettings() {
        when(teamRepository.findById(1L)).thenReturn(team(null));
        assertTrue(service.isReviewRequired(1L));
    }

    @Test
    @DisplayName("团队显式关闭审批时返回 false")
    void explicitDisabled() {
        when(teamRepository.findById(1L)).thenReturn(team("{\"reviewRequired\":false}"));
        assertFalse(service.isReviewRequired(1L));
    }

    @Test
    @DisplayName("脏 settings JSON 按开启处理（fail-closed）")
    void corruptSettingsFailsClosed() {
        when(teamRepository.findById(1L)).thenReturn(team("not-a-json"));
        assertTrue(service.isReviewRequired(1L));
    }

    @Test
    @DisplayName("审批关闭时任何角色上传都直接 published 且不豁免留痕")
    void reviewDisabledPublishesAll() {
        when(teamRepository.findById(1L)).thenReturn(team("{\"reviewRequired\":false}"));
        TeamReviewPolicyService.InitialStatus r = service.resolveInitialStatus(1L);
        assertEquals(ReviewStatus.PUBLISHED.getCode(), r.reviewStatus());
        assertFalse(r.bypassed());
    }

    @Test
    @DisplayName("审批开启 + ADMIN 上传：published 且标记豁免")
    void adminBypass() {
        when(teamRepository.findById(1L)).thenReturn(team(null));
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(identityProvider.getCurrentUserId()).thenReturn(100L);
        when(authorizationService.getRole(1L, 100L)).thenReturn(MemberRole.ADMIN);
        TeamReviewPolicyService.InitialStatus r = service.resolveInitialStatus(1L);
        assertEquals(ReviewStatus.PUBLISHED.getCode(), r.reviewStatus());
        assertTrue(r.bypassed());
        assertEquals(MemberRole.ADMIN, r.role());
    }

    @Test
    @DisplayName("审批开启 + MEMBER 上传：in_review 不豁免")
    void memberGoesToInReview() {
        when(teamRepository.findById(1L)).thenReturn(team(null));
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(identityProvider.getCurrentUserId()).thenReturn(200L);
        when(authorizationService.getRole(1L, 200L)).thenReturn(MemberRole.MEMBER);
        TeamReviewPolicyService.InitialStatus r = service.resolveInitialStatus(1L);
        assertEquals(ReviewStatus.IN_REVIEW.getCode(), r.reviewStatus());
        assertFalse(r.bypassed());
    }

    @Test
    @DisplayName("审批开启 + 角色判不出来（非成员）：fail-closed 进 in_review")
    void unknownRoleFailsClosed() {
        when(teamRepository.findById(1L)).thenReturn(team(null));
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(identityProvider.getCurrentUserId()).thenReturn(999L);
        when(authorizationService.getRole(1L, 999L)).thenReturn(null);
        TeamReviewPolicyService.InitialStatus r = service.resolveInitialStatus(1L);
        assertEquals(ReviewStatus.IN_REVIEW.getCode(), r.reviewStatus());
        assertFalse(r.bypassed());
    }

    // ===== V2 双模式判态：审批开关是根开关，扫描裁决只在免审模式兜底 =====

    @Test
    @DisplayName("免审团队 + 扫描 CLEAN：自动放行 published")
    void reviewOffWithCleanScanAutoPublishes() {
        when(teamRepository.findById(1L)).thenReturn(team("{\"reviewRequired\":false}"));
        TeamReviewPolicyService.InitialStatus r = service.resolveInitialStatus(1L, ScanVerdict.CLEAN);
        assertEquals(ReviewStatus.PUBLISHED.getCode(), r.reviewStatus());
        assertFalse(r.bypassed());
    }

    @Test
    @DisplayName("免审团队 + 扫描 SUSPICIOUS：强制转 in_review（无视免审）")
    void reviewOffWithSuspiciousScanForcesReview() {
        when(teamRepository.findById(1L)).thenReturn(team("{\"reviewRequired\":false}"));
        TeamReviewPolicyService.InitialStatus r = service.resolveInitialStatus(1L, ScanVerdict.SUSPICIOUS);
        assertEquals(ReviewStatus.IN_REVIEW.getCode(), r.reviewStatus());
        assertFalse(r.bypassed());
    }

    @Test
    @DisplayName("扫描 DUPLICATE：返回硬卡状态码，拒绝上传（普通成员）")
    void duplicateScanBlocksUpload() {
        when(teamRepository.findById(1L)).thenReturn(team("{\"reviewRequired\":false}"));
        TeamReviewPolicyService.InitialStatus r = service.resolveInitialStatus(1L, ScanVerdict.DUPLICATE);
        assertEquals(ScanVerdict.BLOCKED_CODE, r.reviewStatus());
    }

    @Test
    @DisplayName("管理员上传 + 扫描 DUPLICATE：同样硬卡，不豁免")
    void duplicateScanBlocksAdminToo() {
        when(teamRepository.findById(1L)).thenReturn(team(null));
        when(authorizationService.isPlatformAdmin()).thenReturn(true);
        TeamReviewPolicyService.InitialStatus r = service.resolveInitialStatus(1L, ScanVerdict.DUPLICATE);
        assertEquals(ScanVerdict.BLOCKED_CODE, r.reviewStatus());
    }

    @Test
    @DisplayName("免审团队 + 扫描裁决为 null：fail-closed 转 in_review")
    void reviewOffWithNullVerdictFailsClosed() {
        when(teamRepository.findById(1L)).thenReturn(team("{\"reviewRequired\":false}"));
        TeamReviewPolicyService.InitialStatus r = service.resolveInitialStatus(1L, null);
        assertEquals(ReviewStatus.IN_REVIEW.getCode(), r.reviewStatus());
    }

    @Test
    @DisplayName("审批开启团队 + 扫描 SUSPICIOUS：仍走 in_review（开关是根开关）")
    void reviewOnIgnoresScanVerdict() {
        when(teamRepository.findById(1L)).thenReturn(team(null));
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(identityProvider.getCurrentUserId()).thenReturn(200L);
        when(authorizationService.getRole(1L, 200L)).thenReturn(MemberRole.MEMBER);
        TeamReviewPolicyService.InitialStatus r = service.resolveInitialStatus(1L, ScanVerdict.SUSPICIOUS);
        assertEquals(ReviewStatus.IN_REVIEW.getCode(), r.reviewStatus());
    }

    @Test
    @DisplayName("审批开启 + 平台超管 + 扫描 SUSPICIOUS：方案乙先落待确认态，不在判态阶段入库")
    void platformAdminWithSuspiciousScanWaitsForConfirm() {
        when(teamRepository.findById(1L)).thenReturn(team(null));
        when(authorizationService.isPlatformAdmin()).thenReturn(true);
        TeamReviewPolicyService.InitialStatus r = service.resolveInitialStatus(1L, ScanVerdict.SUSPICIOUS);
        assertEquals(ReviewStatus.IN_REVIEW.getCode(), r.reviewStatus());
        assertFalse(r.bypassed());
    }

    @Test
    @DisplayName("审批开启 + 团队 ADMIN + 扫描 SUSPICIOUS：同样先落待确认态")
    void teamAdminWithSuspiciousScanWaitsForConfirm() {
        when(teamRepository.findById(1L)).thenReturn(team(null));
        when(authorizationService.isPlatformAdmin()).thenReturn(false);
        when(identityProvider.getCurrentUserId()).thenReturn(100L);
        when(authorizationService.getRole(1L, 100L)).thenReturn(MemberRole.ADMIN);
        TeamReviewPolicyService.InitialStatus r = service.resolveInitialStatus(1L, ScanVerdict.SUSPICIOUS);
        assertEquals(ReviewStatus.IN_REVIEW.getCode(), r.reviewStatus());
        assertFalse(r.bypassed());
    }

    @Test
    @DisplayName("审批开启 + 管理员 + 扫描 CLEAN：既有豁免仍生效，直接 published")
    void adminWithCleanScanStillBypasses() {
        when(teamRepository.findById(1L)).thenReturn(team(null));
        when(authorizationService.isPlatformAdmin()).thenReturn(true);
        TeamReviewPolicyService.InitialStatus r = service.resolveInitialStatus(1L, ScanVerdict.CLEAN);
        assertEquals(ReviewStatus.PUBLISHED.getCode(), r.reviewStatus());
        assertTrue(r.bypassed());
    }
}
