package com.airag.domain.quota;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * {@link QuotaService} 单元测试。
 *
 * <p>覆盖核心语义：开关关闭放行、软限放行带告警、硬限拒绝带用量、统计异常 fail-open、
 * 各维度独立判定。</p>
 */
@ExtendWith(MockitoExtension.class)
class QuotaServiceTest {

    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Mock
    private KnowledgeItemRepository knowledgeItemRepository;

    private QuotaProperties properties;
    private QuotaService service;

    @BeforeEach
    void setUp() {
        properties = new QuotaProperties();
        service = new QuotaService(properties, knowledgeBaseRepository, knowledgeItemRepository);
    }

    @Test
    @DisplayName("总开关关闭时直接放行，且不查任何用量")
    void disabledAlwaysAllows() {
        properties.setEnabled(false);
        properties.setDefaultModeName("ENFORCE");

        QuotaCheckResult result = service.checkUpload(1L, 1L, 999_999_999L);

        assertTrue(result.isAllowed());
        assertFalse(result.hasViolations());
        // 开关关闭时不应该产生任何 DB 查询——这是"链路与原实现完全一致"的证据
        verify(knowledgeItemRepository, never()).countByKbId(anyLong());
        verify(knowledgeItemRepository, never()).sumStorageBytesByKbId(anyLong());
    }

    @Test
    @DisplayName("未超限时放行且无违规项")
    void underLimitAllows() {
        properties.setEnabled(true);
        properties.setDefaultModeName("ENFORCE");
        properties.setKbItemCountLimit(100L);
        when(knowledgeItemRepository.countByKbId(1L)).thenReturn(10);
        when(knowledgeItemRepository.sumStorageBytesByKbId(1L)).thenReturn(1024L);

        QuotaCheckResult result = service.checkUpload(1L, null, 1024L);

        assertTrue(result.isAllowed());
        assertFalse(result.hasViolations());
    }

    @Test
    @DisplayName("硬限命中时拒绝，并带回当前用量与上限")
    void enforceModeBlocksWithUsage() {
        properties.setEnabled(true);
        properties.setDefaultModeName("ENFORCE");
        properties.setKbItemCountLimit(100L);
        when(knowledgeItemRepository.countByKbId(1L)).thenReturn(100);
        when(knowledgeItemRepository.sumStorageBytesByKbId(1L)).thenReturn(0L);

        QuotaCheckResult result = service.checkUpload(1L, null, 1L);

        assertFalse(result.isAllowed());
        assertTrue(result.hasViolations());
        Map<String, Object> violation = castMap(result.getViolations().get("KB_ITEM_COUNT"));
        assertNotNull(violation);
        assertEquals(100L, violation.get("limit"));
        assertEquals(100L, violation.get("current"));
        assertEquals(1L, violation.get("requested"));
        // 错误文案必须带用量，不能是泛化 500
        assertTrue(result.describe().contains("文档数已达上限"));
    }

    @Test
    @DisplayName("软限命中时放行，但违规项仍返回供告警回传")
    void warnModeAllowsWithViolations() {
        properties.setEnabled(true);
        properties.setDefaultModeName("WARN");
        properties.setKbItemCountLimit(100L);
        when(knowledgeItemRepository.countByKbId(1L)).thenReturn(100);
        when(knowledgeItemRepository.sumStorageBytesByKbId(1L)).thenReturn(0L);

        QuotaCheckResult result = service.checkUpload(1L, null, 1L);

        assertTrue(result.isAllowed(), "软限不应阻断上传");
        assertTrue(result.hasViolations(), "软限仍要回传违规项，否则无法告警");
        assertEquals("WARN", castMap(result.getViolations().get("KB_ITEM_COUNT")).get("mode"));
    }

    @Test
    @DisplayName("统计异常时 fail-open 放行，不影响主链路")
    void repositoryFailureDegradesToAllow() {
        properties.setEnabled(true);
        properties.setDefaultModeName("ENFORCE");
        when(knowledgeItemRepository.countByKbId(1L)).thenThrow(new RuntimeException("DB down"));

        QuotaCheckResult result = service.checkUpload(1L, null, 1024L);

        assertTrue(result.isAllowed(), "配额统计失败必须放行，不能把治理能力变成故障放大器");
        assertFalse(result.hasViolations());
    }

    @Test
    @DisplayName("存储字节维度超限独立判定，不与文档数耦合")
    void storageDimensionIndependent() {
        properties.setEnabled(true);
        properties.setDefaultModeName("ENFORCE");
        properties.setKbItemCountLimit(10000L);
        properties.setKbStorageBytesLimit(1000L);
        when(knowledgeItemRepository.countByKbId(1L)).thenReturn(5);
        when(knowledgeItemRepository.sumStorageBytesByKbId(1L)).thenReturn(900L);

        QuotaCheckResult result = service.checkUpload(1L, null, 200L);

        assertFalse(result.isAllowed());
        assertTrue(result.getViolations().containsKey("KB_STORAGE_BYTES"));
        assertFalse(result.getViolations().containsKey("KB_ITEM_COUNT"),
                "文档数未超限不应出现在违规项里");
    }

    @Test
    @DisplayName("团队日上传量维度：传入 teamId 才检查")
    void dailyUploadCheckedOnlyWithTeamId() {
        properties.setEnabled(true);
        properties.setDefaultModeName("ENFORCE");
        properties.setTeamDailyUploadLimit(10L);
        when(knowledgeItemRepository.countByKbId(1L)).thenReturn(0);
        when(knowledgeItemRepository.sumStorageBytesByKbId(1L)).thenReturn(0L);

        // 不传 teamId：不查团队维度
        QuotaCheckResult withoutTeam = service.checkUpload(1L, null, 1L);
        assertTrue(withoutTeam.isAllowed());
        verify(knowledgeBaseRepository, never()).findIdsByTeamId(any());

        // 传 teamId 且超限：拒绝
        when(knowledgeBaseRepository.findIdsByTeamId(2L)).thenReturn(List.of(1L, 3L));
        when(knowledgeItemRepository.countTodayUploadsByTeam(anyLong(), any(), any())).thenReturn(10L);
        QuotaCheckResult withTeam = service.checkUpload(1L, 2L, 1L);
        assertFalse(withTeam.isAllowed());
        assertTrue(withTeam.getViolations().containsKey("TEAM_DAILY_UPLOAD_COUNT"));
    }

    @Test
    @DisplayName("新建知识库时的团队 KB 数检查")
    void createKnowledgeBaseQuota() {
        properties.setEnabled(true);
        properties.setDefaultModeName("ENFORCE");
        properties.setTeamKbCountLimit(50L);
        when(knowledgeBaseRepository.countByTeamId(7L)).thenReturn(50L);

        QuotaCheckResult result = service.checkCreateKnowledgeBase(7L);

        assertFalse(result.isAllowed());
        assertTrue(result.getViolations().containsKey("TEAM_KB_COUNT"));
    }

    @Test
    @DisplayName("用量快照包含四个维度，单维度异常不影响其它维度")
    void describeUsageSurvivesPartialFailure() {
        properties.setEnabled(true);
        when(knowledgeBaseRepository.countByTeamId(7L)).thenReturn(3L);
        when(knowledgeItemRepository.countByKbId(1L)).thenReturn(8);
        when(knowledgeItemRepository.sumStorageBytesByKbId(1L)).thenThrow(new RuntimeException("timeout"));

        Map<String, Object> usage = service.describeUsage(1L, 7L);

        assertTrue(usage.containsKey("TEAM_KB_COUNT"));
        assertTrue(usage.containsKey("KB_ITEM_COUNT"));
        assertTrue(usage.containsKey("KB_STORAGE_BYTES"));
        assertTrue(usage.containsKey("TEAM_DAILY_UPLOAD_COUNT"));
        assertEquals(8L, castMap(usage.get("KB_ITEM_COUNT")).get("current"));
        assertEquals(null, castMap(usage.get("KB_STORAGE_BYTES")).get("current"),
                "失败的维度 current 为 null，但不抛出");
    }

    @Test
    @DisplayName("非法 mode 配置回退 WARN，不能因为配置写错而拒绝上传")
    void invalidModeFallsBackToWarn() {
        properties.setDefaultModeName("NOT_A_MODE");
        assertEquals(QuotaPolicy.Mode.WARN, properties.getDefaultMode());
    }

    @Test
    @DisplayName("QuotaPolicy 边界：等于上限时不超，超过才超")
    void policyBoundary() {
        QuotaPolicy policy = new QuotaPolicy(QuotaDimension.KB_ITEM_COUNT, 100L, QuotaPolicy.Mode.ENFORCE);
        assertFalse(policy.isExceeded(99L, 1L), "99+1=100 等于上限，不算超");
        assertTrue(policy.isExceeded(100L, 1L), "100+1=101 超过上限");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> castMap(Object value) {
        return (Map<String, Object>) value;
    }
}
