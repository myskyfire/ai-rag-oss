package com.airag.framework.auth.interceptor;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InternalCallbackAuthInterceptorTest {

    private static final String SYS_ID = "test-sys-id";
    private static final String SECRET = "test-secret";
    private static final String CALLBACK_ID = "callback-test-id-0001";

    @Test
    void shouldRejectWhenSignatureMissing() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        MockHttpServletResponse response = new MockHttpServletResponse();
        InternalCallbackAuthInterceptor interceptor = interceptor(true);

        boolean result = interceptor.preHandle(request, response, null);

        assertFalse(result);
        assertEquals(401, response.getStatus());
    }

    @Test
    void shouldRejectV1Signature() throws Exception {
        HttpServletRequest request = signedRequest("legacy|1700000000000|MD5");
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean result = interceptor(true).preHandle(request, response, null);

        assertFalse(result);
        assertEquals(401, response.getStatus());
    }

    @Test
    void shouldRejectReplayWhenNonceAlreadyReserved() throws Exception {
        HttpServletRequest request = signedRequest(buildToken("nonce-replayed-1234"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean result = interceptor(false).preHandle(request, response, null);

        assertFalse(result);
        assertEquals(401, response.getStatus());
    }

    @Test
    void shouldRejectWhenRedisUnavailable() throws Exception {
        HttpServletRequest request = signedRequest(buildToken("nonce-redis-down-123"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("down"));

        boolean result = new InternalCallbackAuthInterceptor(SYS_ID, SECRET, redis).preHandle(request, response, null);

        assertFalse(result);
        assertEquals(401, response.getStatus());
    }

    @Test
    void shouldPassWhenV2SignatureAndFreshNonceAreValid() throws Exception {
        HttpServletRequest request = signedRequest(buildToken("nonce-fresh-value-123"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean result = interceptor(true).preHandle(request, response, null);

        assertTrue(result);
        assertEquals(200, response.getStatus());
        verify(request).setAttribute(InternalCallbackAuthInterceptor.CALLBACK_ID_ATTRIBUTE, CALLBACK_ID);
    }

    @Test
    void shouldRequireSignedCallbackIdHeader() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("sysid")).thenReturn(SYS_ID);
        when(request.getHeader("sign-server-auth")).thenReturn(buildToken("nonce-no-callback-123"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean result = interceptor(true).preHandle(request, response, null);

        assertFalse(result);
        assertEquals(401, response.getStatus());
    }

    @Test
    void shouldBindOnlyMatchingAuthenticatedCallbackId() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(InternalCallbackAuthInterceptor.CALLBACK_ID_ATTRIBUTE)).thenReturn(CALLBACK_ID);

        assertTrue(InternalCallbackAuthInterceptor.isCallbackIdBound(request, CALLBACK_ID));
        assertFalse(InternalCallbackAuthInterceptor.isCallbackIdBound(request, "another-callback-id-0002"));
    }

    @SuppressWarnings("unchecked")
    private InternalCallbackAuthInterceptor interceptor(boolean reserveSucceeds) {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(any(), eq("1"), any(Duration.class))).thenReturn(reserveSucceeds);
        return new InternalCallbackAuthInterceptor(SYS_ID, SECRET, redis);
    }

    private HttpServletRequest signedRequest(String token) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("sysid")).thenReturn(SYS_ID);
        when(request.getHeader("sign-server-auth")).thenReturn(token);
        when(request.getHeader("x-callback-id")).thenReturn(CALLBACK_ID);
        return request;
    }

    private String buildToken(String nonce) {
        String timestamp = String.valueOf(System.currentTimeMillis());
        String content = SYS_ID + "|" + timestamp + "|" + nonce;
        return content + "|" + hmacSha256Upper(content + "|" + CALLBACK_ID, SECRET);
    }

    private static String hmacSha256Upper(String message, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8))).toUpperCase();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
