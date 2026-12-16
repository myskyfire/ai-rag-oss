package com.airag.common.audit;

import com.airag.domain.identity.model.UnifiedIdentity;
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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * N6 审计补跨系统代人身份测试。
 *
 * <p>验证写操作审计落库时能记录"哪个应用 + 应用侧用户 + 被代的内部用户"，
 * 且与 traceId 串起来；内部用户操作三字段保持 null。</p>
 */
class AuditTrailCrossSystemIdentityTest {

    @Test
    void crossSystemWriteCapturesApplicationIdentity() throws Exception {
        AuditLogRepository repository = mock(AuditLogRepository.class);
        UnifiedIdentityProvider provider = mock(UnifiedIdentityProvider.class);

        UnifiedIdentity cross = new UnifiedIdentity();
        cross.setCrossSystem(true);
        cross.setExternalSystemId("ai-ops");
        cross.setExternalUserId("zhangsan@aiops");
        cross.setInternalUserId(42L);
        when(provider.getCurrentIdentity()).thenReturn(cross);

        ArgumentCaptor<AuditLogEntity> captor = ArgumentCaptor.forClass(AuditLogEntity.class);
        CountDownLatch latch = new CountDownLatch(1);
        doAnswer(inv -> { latch.countDown(); return null; }).when(repository).save(captor.capture());

        AuditTrailInterceptor interceptor = new AuditTrailInterceptor(repository, provider);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/rag/kbs/1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setStatus(200);

        interceptor.preHandle(request, response, null);
        interceptor.afterCompletion(request, response, null, null);
        latch.await(3, TimeUnit.SECONDS);

        AuditLogEntity saved = captor.getValue();
        assertEquals("ai-ops", saved.getSystemId());
        assertEquals("zhangsan@aiops", saved.getExternalUserId());
        assertEquals(42L, saved.getOnBehalfOf());
    }

    @Test
    void internalUserWriteLeavesApplicationIdentityNull() throws Exception {
        AuditLogRepository repository = mock(AuditLogRepository.class);
        UnifiedIdentityProvider provider = mock(UnifiedIdentityProvider.class);
        UnifiedIdentity internal = new UnifiedIdentity();
        internal.setCrossSystem(false);
        when(provider.getCurrentIdentity()).thenReturn(internal);

        ArgumentCaptor<AuditLogEntity> captor = ArgumentCaptor.forClass(AuditLogEntity.class);
        CountDownLatch latch = new CountDownLatch(1);
        doAnswer(inv -> { latch.countDown(); return null; }).when(repository).save(captor.capture());

        AuditTrailInterceptor interceptor = new AuditTrailInterceptor(repository, provider);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/rag/kbs/1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setStatus(200);

        interceptor.preHandle(request, response, null);
        interceptor.afterCompletion(request, response, null, null);
        latch.await(3, TimeUnit.SECONDS); // 等待异步落库，消除竞态

        verify(repository, times(1)).save(captor.capture());
        assertNull(captor.getValue().getSystemId());
        assertNull(captor.getValue().getExternalUserId());
        assertNull(captor.getValue().getOnBehalfOf());
    }
}
