package com.airag.common.audit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** G9 请求体脱敏：JSON 与表单两种格式的凭据字段必须被掩码，普通字段保留。 */
class RequestBodyCaptureFilterTest {

    @Test
    void redactsJsonCredentials() {
        String body = "{\"username\":\"zhangsan\",\"password\":\"s3cr3t!\",\"api_key\":\"sk-12345\"}";
        String safe = RequestBodyCaptureFilter.redact(body);
        assertTrue(safe.contains("\"username\":\"zhangsan\""));
        assertTrue(safe.contains("\"password\":\"***\""));
        assertTrue(safe.contains("\"api_key\":\"***\""));
        assertFalse(safe.contains("s3cr3t"));
        assertFalse(safe.contains("sk-12345"));
    }

    @Test
    void redactsFormCredentials() {
        String body = "user=zhangsan&token=abc.def.ghi&apiKey=xyz";
        String safe = RequestBodyCaptureFilter.redact(body);
        assertTrue(safe.contains("user=zhangsan"));
        assertTrue(safe.contains("token=***"));
        assertTrue(safe.contains("apiKey=***"));
        assertFalse(safe.contains("abc.def.ghi"));
    }

    @Test
    void redactsWithWhitespaceAroundColon() {
        String body = "{\"secret\" : \"my-secret-value\"}";
        String safe = RequestBodyCaptureFilter.redact(body);
        assertTrue(safe.contains("\"***\""));
        assertFalse(safe.contains("my-secret-value"));
    }

    @Test
    void nonSensitiveBodyUnchanged() {
        String body = "{\"query\":\"向量检索原理\",\"topK\":8}";
        assertEquals(body, RequestBodyCaptureFilter.redact(body));
    }

    @Test
    void emptyBodyUnchanged() {
        assertEquals("", RequestBodyCaptureFilter.redact(""));
        assertEquals(null, RequestBodyCaptureFilter.redact(null));
    }
}
