package com.airag.common.audit;

import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.infrastructure.entity.AuditLogEntity;
import com.airag.infrastructure.repository.AuditLogRepository;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.HandlerMapping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 鉴权拒绝审计记录器测试（G1）。
 */
class AuditDeniedRecorderTest {

    private AuditDeniedRecorder recorder(AuditLogRepository repository,
                                         AuditDenialDeduplicator dedup) {
        return new AuditDeniedRecorder(repository, dedup, mock(UnifiedIdentityProvider.class));
    }

    @Test
    void disabledByDefaultDoesNothing() throws Exception {
        AuditLogRepository repository = mock(AuditLogRepository.class);
        AuditDeniedRecorder recorder = recorder(repository, new AuditDenialDeduplicator());
        // enabled 默认 false

        recorder.recordIfDenied(new MockHttpServletRequest("GET", "/rag/kbs/1"), 403, 5L);
        Thread.sleep(150L);

        verify(repository, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void nonDenyStatusDoesNothing() throws Exception {
        AuditLogRepository repository = mock(AuditLogRepository.class);
        AuditDeniedRecorder recorder = recorder(repository, new AuditDenialDeduplicator());
        recorder.setEnabledForTest(true);

        recorder.recordIfDenied(new MockHttpServletRequest("GET", "/rag/kbs/1"), 200, 5L);
        recorder.recordIfDenied(new MockHttpServletRequest("GET", "/rag/kbs/1"), 404, 5L);
        Thread.sleep(150L);

        verify(repository, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void deniedWritesTemplatePathAndOutcome() throws Exception {
        AuditLogRepository repository = mock(AuditLogRepository.class);
        AuditDenialDeduplicator dedup = new AuditDenialDeduplicator();
        AuditDeniedRecorder recorder = recorder(repository, dedup);
        recorder.setEnabledForTest(true);

        ArgumentCaptor<AuditLogEntity> captor = ArgumentCaptor.forClass(AuditLogEntity.class);
        CountDownLatch latch = new CountDownLatch(1);
        doAnswer(inv -> { latch.countDown(); return null; }).when(repository).save(captor.capture());

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/rag/kbs/12345");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/rag/kbs/{kbId}");
        recorder.recordIfDenied(request, 403, 12L);
        assertTrue(latch.await(3, TimeUnit.SECONDS), "审计落库应异步完成");

        AuditLogEntity saved = captor.getValue();
        assertEquals("denied", saved.getOutcome());
        assertFalse(saved.getSuccess());
        assertEquals("access.denied", saved.getAction());
        assertEquals("/rag/kbs/{kbId}", saved.getPath(), "只落路由模板，不落原始 URL");
        assertEquals("/rag/kbs/{kbId}", saved.getRouteTemplate());
        assertEquals(403, saved.getStatusCode());
    }

    @Test
    void duplicateDeniedWithinWindowSuppressed() throws Exception {
        AuditLogRepository repository = mock(AuditLogRepository.class);
        AuditDeniedRecorder recorder = recorder(repository, new AuditDenialDeduplicator());
        recorder.setEnabledForTest(true);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/rag/kbs/999");
        recorder.recordIfDenied(request, 401, 5L);
        recorder.recordIfDenied(request, 401, 5L);
        Thread.sleep(150L);

        verify(repository, org.mockito.Mockito.times(1)).save(org.mockito.ArgumentMatchers.any());
    }
}
