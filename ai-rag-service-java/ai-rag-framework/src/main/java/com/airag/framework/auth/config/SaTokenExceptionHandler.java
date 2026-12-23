package com.airag.framework.auth.config;

import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.exception.NotPermissionException;
import com.airag.common.constant.ErrorCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 全局 sa-token 异常 → JSON 401/403 响应。
 *
 * <p>优先级必须高于 {@code GlobalExceptionHandler}（其兜底 {@code Exception} handler
 * 会吞掉 {@link NotLoginException} 变成 500），因此这里显式声明
 * {@code @Order(HIGHEST_PRECEDENCE)}，而 GlobalExceptionHandler 让位为 +1。</p>
 *
 * <p>同时返回真实的 HTTP 状态码（401/403），而不仅是业务码——外部调用方、网关与前端
 * 的认证失败处理都依赖 HTTP 状态语义。</p>
 *
 * @author Copilot
 * @since 2026-07-01
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SaTokenExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(SaTokenExceptionHandler.class);

    /**
     * 未登录/会话失效 → HTTP 401 + 业务码 401。
     *
     * @param e sa-token 未登录异常
     * @return 401 响应
     */
    @ExceptionHandler(NotLoginException.class)
    public ResponseEntity<ErrorBody> handleNotLogin(NotLoginException e) {
        log.debug("未登录访问: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorBody(ErrorCodes.UNAUTHORIZED, "未登录或会话已过期"));
    }

    /**
     * 已登录但缺少所需权限 → HTTP 403 + 业务码 403。
     *
     * @param e sa-token 无权限异常
     * @return 403 响应
     */
    @ExceptionHandler(NotPermissionException.class)
    public ResponseEntity<ErrorBody> handleNotPermission(NotPermissionException e) {
        log.debug("无权限访问: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorBody(ErrorCodes.FORBIDDEN, "无权限访问该资源"));
    }

    /** 与 ApiResponse 结构一致，避免依赖 web 层 */
    public static class ErrorBody {
        private String code;
        private String message;
        private String traceId;
        private Object data;

        public ErrorBody(String code, String message) {
            this.code = code;
            this.message = message;
            this.traceId = "";
            this.data = null;
        }

        public String getCode() { return code; }
        public String getMessage() { return message; }
        public String getTraceId() { return traceId; }
        public Object getData() { return data; }
    }
}
