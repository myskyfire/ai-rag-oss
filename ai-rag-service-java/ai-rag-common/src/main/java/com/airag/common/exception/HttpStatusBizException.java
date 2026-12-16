package com.airag.common.exception;

/**
 * 携带显式 HTTP 状态码的业务异常，仍使用统一 ApiResponse 错误信封返回。
 */
public class HttpStatusBizException extends BizException {

    private final int statusCode;

    public HttpStatusBizException(int statusCode, String code, String message) {
        super(code, message);
        this.statusCode = statusCode;
    }

    public int getStatusCode() {
        return statusCode;
    }
}
