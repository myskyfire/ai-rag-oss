package com.airag.domain.quota;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.TeamStorageQuotaEntity;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.TeamStorageQuotaRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * {@link QuotaService} 单元测试——只覆盖团队存储额度一个维度。
 *
 * <p>核心语义：默认额度 10GB、团队单独配置优先、超额硬拦截、无团队归属放行、
 * 统计异常 fail-open、上传前检查不产生孤儿文件。</p>
 */
@ExtendWith(MockitoExtension.class)
class QuotaServiceTest {

    private static final Long TEAM_ID = 7L;
    private static final List<Long> TEAM_KB_IDS = List.of(1L, 3L);

    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Mock
    private KnowledgeItemRepository knowledgeItemRepository;

    @Mock
    private TeamStorageQuotaRepository teamStorageQuotaRepository;

    private QuotaProperties properties;
    private QuotaService service;

    @BeforeEach
    void setUp() {
        properties = new QuotaProperties();
        service = new QuotaService(properties, knowledgeBaseRepository, knowledgeItemRepository,
                teamStorageQuotaRepository);
    }

    private void stubTeamKb() {
        when(knowledgeBaseRepository.findIdsByTeamId(TEAM_ID)).thenReturn(TEAM_KB_IDS);
    }

    @Test
    @DisplayName("总开关关闭时直接放行，且不查任何用量")
    void disabledAlwaysAllows() {
        properties.setEnabled(false);
        QuotaCheckResult result = service.checkUpload(1L, TEAM_ID, 999_999_999L);
        assertTrue(result.isAllowed());
        assertFalse(result.hasViolations());
        verify(knowledgeItemRepository, never()).sumStorageBytesByKbIds(any());
    }

    @Test
    @DisplayName("未超限时放行且无违规项")
    void underLimitAllows() {
        stubTeamKb();
        when(knowledgeItemRepository.sumStorageBytesByKbIds(TEAM_KB_IDS)).thenReturn(1024L);
        QuotaCheckResult result = service.checkUpload(1L, TEAM_ID, 1024L);
        assertTrue(result.isAllowed());
        assertFalse(result.hasViolations());
    }

    @Test
    @DisplayName("等于上限时不拦截，超过才拦截")
    void boundaryAtLimit() {
        stubTeamKb();
        when(knowledgeItemRepository.sumStorageBytesByKbIds(TEAM_KB_IDS)).thenReturn(100L);
        TeamStorageQuotaEntity cfg = new TeamStorageQuotaEntity();
        cfg.setTeamId(TEAM_ID);
        cfg.setQuotaBytes(100L);
        when(teamStorageQuotaRepository.findByTeamId(TEAM_ID)).thenReturn(cfg);

        assertTrue(service.checkUpload(1L, TEAM_ID, 0L).isAllowed(), "等于上限不算超");
        assertFalse(service.checkUpload(1L, TEAM_ID, 1L).isAllowed(), "超过上限必须拦截");
    }

    @Test
    @DisplayName("超额硬拦截，并带回当前用量与上限")
    void enforceBlocksWithUsage() {
        stubTeamKb();
        TeamStorageQuotaEntity cfg = new TeamStorageQuotaEntity();
        cfg.setTeamId(TEAM_ID);
        cfg.setQuotaBytes(100L);
        when(teamStorageQuotaRepository.findByTeamId(TEAM_ID)).thenReturn(cfg);
        when(knowledgeItemRepository.sumStorageBytesByKbIds(TEAM_KB_IDS)).thenReturn(100L);
        QuotaCheckResult result = service.checkUpload(1L, TEAM_ID, 1L);
        assertFalse(result.isAllowed());
        assertTrue(result.hasViolations());
        Map<String, Object> violation = castMap(result.getViolations().get("TEAM_STORAGE_BYTES"));
        assertNotNull(violation);
        assertEquals(100L, violation.get("current"));
        assertEquals(1L, violation.get("requested"));
        assertEquals(100L, violation.get("limit"));
        assertTrue(result.describe().contains("团队存储额度已达上限"));
    }

    @Test
    @DisplayName("团队单独配置的额度优先于默认 10GB")
    void teamSpecificLimitWins() {
        stubTeamKb();
        TeamStorageQuotaEntity cfg = new TeamStorageQuotaEntity();
        cfg.setTeamId(TEAM_ID);
        cfg.setQuotaBytes(500L);
        when(teamStorageQuotaRepository.findByTeamId(TEAM_ID)).thenReturn(cfg);
        when(knowledgeItemRepository.sumStorageBytesByKbIds(TEAM_KB_IDS)).thenReturn(400L);

        assertEquals(500L, service.limitOfTeam(TEAM_ID));
        assertFalse(service.checkUpload(1L, TEAM_ID, 200L).isAllowed(), "400+200 超过团队配置的 500");
    }

    @Test
    @DisplayName("无 teamId 时按 kbId 反查；仍无团队归属则放行")
    void noTeamResolvesFromKbThenAllows() {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setTeamId(TEAM_ID);
        when(knowledgeBaseRepository.findById(1L)).thenReturn(kb);
        when(knowledgeBaseRepository.findIdsByTeamId(TEAM_ID)).thenReturn(TEAM_KB_IDS);
        when(knowledgeItemRepository.sumStorageBytesByKbIds(TEAM_KB_IDS)).thenReturn(0L);
        assertTrue(service.checkUpload(1L, null, 1L).isAllowed());
        verify(knowledgeBaseRepository).findById(1L);

        // KB 查不到团队归属：放行
        when(knowledgeBaseRepository.findById(2L)).thenReturn(null);
        assertTrue(service.checkUpload(2L, null, 1L).isAllowed());
    }

    @Test
    @DisplayName("统计异常时 fail-open 放行，不影响主链路")
    void repositoryFailureDegradesToAllow() {
        stubTeamKb();
        when(knowledgeItemRepository.sumStorageBytesByKbIds(TEAM_KB_IDS))
                .thenThrow(new RuntimeException("DB down"));
        QuotaCheckResult result = service.checkUpload(1L, TEAM_ID, 1024L);
        assertTrue(result.isAllowed(), "配额统计失败必须放行，不能把治理能力变成故障放大器");
        assertFalse(result.hasViolations());
    }

    @Test
    @DisplayName("用量快照返回团队的额度与已用两个核心数字")
    void describeUsageReturnsQuotaAndUsed() {
        stubTeamKb();
        when(knowledgeItemRepository.sumStorageBytesByKbIds(TEAM_KB_IDS)).thenReturn(2048L);
        Map<String, Object> usage = service.describeUsage(TEAM_ID);
        assertEquals(TEAM_ID, usage.get("teamId"));
        assertEquals(QuotaProperties.DEFAULT_STORAGE_BYTES, usage.get("quotaBytes"));
        assertEquals(2048L, usage.get("usedBytes"));
    }

    @Test
    @DisplayName("用量统计失败时 usedBytes 为 null，但额度仍展示")
    void describeUsageSurvivesFailure() {
        stubTeamKb();
        when(knowledgeItemRepository.sumStorageBytesByKbIds(TEAM_KB_IDS))
                .thenThrow(new RuntimeException("timeout"));
        Map<String, Object> usage = service.describeUsage(TEAM_ID);
        assertEquals(QuotaProperties.DEFAULT_STORAGE_BYTES, usage.get("quotaBytes"));
        assertEquals(null, usage.get("usedBytes"));
    }

    @Test
    @DisplayName("QuotaPolicy 边界：等于上限时不超，超过才超")
    void policyBoundary() {
        QuotaPolicy policy = new QuotaPolicy(QuotaDimension.TEAM_STORAGE_BYTES, 100L);
        assertFalse(policy.isExceeded(99L, 1L), "99+1=100 等于上限，不算超");
        assertTrue(policy.isExceeded(100L, 1L), "100+1=101 超过上限");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> castMap(Object value) {
        return (Map<String, Object>) value;
    }
}
