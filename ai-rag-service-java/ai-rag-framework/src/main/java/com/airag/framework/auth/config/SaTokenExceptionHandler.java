package com.airag.framework.auth.config;

import cn.dev33.satoken.exception.NotLoginException;
import com.airag.common.constant.ErrorCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 全局 sa-token 异常 → JSON 401 响应。
 *
 * @author Copilot
 * @since 2026-07-01
 */
@RestControllerAdvice
public class SaTokenExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(SaTokenExceptionHandler.class);

    @ExceptionHandler(NotLoginException.class)
    public Object handleNotLogin(NotLoginException e) {
        log.debug("未登录访问: {}", e.getMessage());
        return new ErrorBody(ErrorCodes.UNAUTHORIZED, "未登录或会话已过期");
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
