package com.airag.framework.auth.config;

import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.exception.NotPermissionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 鉴权异常处理回归护栏。
 *
 * <p>未登录/无权限必须返回真实的 HTTP 401/403 与对应业务码，不能被
 * {@code GlobalExceptionHandler} 的 {@code Exception} 兜底吞成 500
 * （e2e 实测曾出现未鉴权 /rag/search 返回 HTTP 500）。</p>
 */
class SaTokenExceptionHandlerTest {

    @Test
    @DisplayName("未登录 → HTTP 401 + 业务码 401")
    void notLoginMapsToHttp401() {
        SaTokenExceptionHandler handler = new SaTokenExceptionHandler();

        ResponseEntity<SaTokenExceptionHandler.ErrorBody> resp =
                handler.handleNotLogin(NotLoginException.newInstance("login", "-1", "未提供token", null));

        assertEquals(HttpStatus.UNAUTHORIZED, resp.getStatusCode());
        assertNotNull(resp.getBody());
        assertEquals("401", resp.getBody().getCode());
    }

    @Test
    @DisplayName("无权限 → HTTP 403 + 业务码 403")
    void notPermissionMapsToHttp403() {
        SaTokenExceptionHandler handler = new SaTokenExceptionHandler();

        ResponseEntity<SaTokenExceptionHandler.ErrorBody> resp =
                handler.handleNotPermission(new NotPermissionException("api:push", "mcp"));

        assertEquals(HttpStatus.FORBIDDEN, resp.getStatusCode());
        assertNotNull(resp.getBody());
        assertEquals("403", resp.getBody().getCode());
    }
}
