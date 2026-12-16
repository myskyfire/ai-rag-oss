package com.airag.common.audit;

import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.infrastructure.entity.AuditLogEntity;
import com.airag.infrastructure.repository.AuditLogRepository;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * 写操作审计 outcome 派生测试（G1）。
 *
 * <p>验证：开关关闭时 outcome 为 null、success 走旧逻辑；开启时按状态派生 outcome，
 * success 由 outcome 派生；异常存在时 2xx 也判 failed。</p>
 */
class AuditTrailOutcomeTest {

    private AuditLogEntity run(int status, Exception ex, boolean outcomeEnabled) throws Exception {
        AuditLogRepository repository = mock(AuditLogRepository.class);
        UnifiedIdentityProvider provider = mock(UnifiedIdentityProvider.class);
        AuditTrailInterceptor interceptor = new AuditTrailInterceptor(repository, provider);
        interceptor.setOutcomeEnabledForTest(outcomeEnabled);

        ArgumentCaptor<AuditLogEntity> captor = ArgumentCaptor.forClass(AuditLogEntity.class);
        CountDownLatch latch = new CountDownLatch(1);
        doAnswer(inv -> { latch.countDown(); return null; }).when(repository).save(captor.capture());

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/rag/kbs/1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setStatus(status);
        interceptor.preHandle(request, response, null);
        interceptor.afterCompletion(request, response, null, ex);
        assertTrue(latch.await(3, TimeUnit.SECONDS));
        return captor.getValue();
    }

    @Test
    void disabledKeepsLegacySuccessOnly() throws Exception {
        AuditLogEntity log = run(200, null, false);
        assertNull(log.getOutcome(), "开关关闭不写 outcome");
        assertEquals(true, log.getSuccess());

        AuditLogEntity failed = run(500, null, false);
        assertNull(failed.getOutcome());
        assertEquals(false, failed.getSuccess());
    }

    @Test
    void successStatusDerivesSuccessOutcome() throws Exception {
        AuditLogEntity log = run(200, null, true);
        assertEquals("success", log.getOutcome());
        assertEquals(true, log.getSuccess());
    }

    @Test
    void clientErrorDerivesFailedOutcome() throws Exception {
        AuditLogEntity log = run(422, null, true);
        assertEquals("failed", log.getOutcome());
        assertEquals(false, log.getSuccess());
    }

    @Test
    void serverErrorDerivesFailedOutcome() throws Exception {
        AuditLogEntity log = run(500, null, true);
        assertEquals("failed", log.getOutcome());
        assertEquals(false, log.getSuccess());
    }

    @Test
    void exceptionOnSuccessStatusStillDerivesFailed() throws Exception {
        AuditLogEntity log = run(200, new RuntimeException("boom"), true);
        assertEquals("failed", log.getOutcome());
        assertEquals(false, log.getSuccess());
    }

    @Test
    void redirectStatusDerivesAccepted() throws Exception {
        AuditLogEntity log = run(302, null, true);
        assertEquals("accepted", log.getOutcome());
        assertEquals(true, log.getSuccess());
    }
}
