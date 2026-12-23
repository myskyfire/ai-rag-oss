package com.airag.common.exception;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.response.ApiResponse;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

/**
 * GlobalExceptionHandler 单元测试。
 *
 * @author Copilot
 * @since 2026-06-23
 */
public class GlobalExceptionHandlerTest {

    /**
     * Given 业务异常
     * When 调用 handleBizException
     * Then 返回业务异常的错误码和消息。
     */
    @Test
    public void shouldReturnBizErrorWhenBizExceptionHandled() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ResponseEntity<ApiResponse<Void>> responseEntity = handler.handleBizException(
                new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "知识库不存在"));
        ApiResponse<Void> response = responseEntity.getBody();

        Assert.assertNotNull(response);

        Assert.assertEquals(ErrorCodes.RESOURCE_NOT_FOUND, response.getCode());
        Assert.assertEquals("知识库不存在", response.getMessage());
        Assert.assertNotNull(response.getTraceId());
    }

    /**
     * Given 控制器显式声明 HTTP 冲突
     * When 调用回调状态异常处理器
     * Then 保留 HTTP 409，供调用方停止盲目重试。
     */
    @Test
    public void shouldPreserveResponseStatusExceptionHttpStatus() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ResponseEntity<ApiResponse<Void>> responseEntity = handler.handleResponseStatusException(
                new ResponseStatusException(HttpStatus.CONFLICT, "callbackId 已绑定到另一份回调内容"));

        Assert.assertEquals(HttpStatus.CONFLICT, responseEntity.getStatusCode());
        Assert.assertNotNull(responseEntity.getBody());
        Assert.assertEquals("409", responseEntity.getBody().getCode());
    }

    /**
     * Given 未匹配到任何 Controller 的请求
     * When 抛出 NoResourceFoundException
     * Then 返回 HTTP 404，而不是被兜底吞成 500。
     */
    @Test
    public void shouldReturn404WhenNoResourceFound() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ResponseEntity<ApiResponse<Void>> responseEntity = handler.handleNoResourceFound(
                new org.springframework.web.servlet.resource.NoResourceFoundException(
                        org.springframework.http.HttpMethod.GET, "/rag/nope", ""));

        Assert.assertEquals(HttpStatus.NOT_FOUND, responseEntity.getStatusCode());
        Assert.assertNotNull(responseEntity.getBody());
        Assert.assertEquals(ErrorCodes.RESOURCE_NOT_FOUND, responseEntity.getBody().getCode());
    }

    /**
     * Given 对只支持 POST 的端点发起 GET 请求
     * When 抛出 HttpRequestMethodNotSupportedException
     * Then 返回 HTTP 405，而不是 500。
     */
    @Test
    public void shouldReturn405WhenMethodNotSupported() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ResponseEntity<ApiResponse<Void>> responseEntity = handler.handleMethodNotSupported(
                new org.springframework.web.HttpRequestMethodNotSupportedException("GET"));

        Assert.assertEquals(HttpStatus.METHOD_NOT_ALLOWED, responseEntity.getStatusCode());
        Assert.assertNotNull(responseEntity.getBody());
        Assert.assertEquals("405", responseEntity.getBody().getCode());
    }

    /**
     * Given 向 multipart 上传端点发送 application/json
     * When 抛出 HttpMediaTypeNotSupportedException
     * Then 返回 HTTP 415，而不是 500。
     */
    @Test
    public void shouldReturn415WhenMediaTypeNotSupported() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ResponseEntity<ApiResponse<Void>> responseEntity = handler.handleMediaTypeNotSupported(
                new org.springframework.web.HttpMediaTypeNotSupportedException(
                        org.springframework.http.MediaType.APPLICATION_JSON,
                        java.util.List.of(org.springframework.http.MediaType.MULTIPART_FORM_DATA)));

        Assert.assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, responseEntity.getStatusCode());
        Assert.assertNotNull(responseEntity.getBody());
        Assert.assertEquals("415", responseEntity.getBody().getCode());
    }

    /**
     * Given 任意未知异常
     * When 调用兜底 handleException
     * Then 返回 SYSTEM_ERROR 错误码，避免异常落到外部框架 handler。
     */
    @Test
    public void shouldReturnSystemErrorWhenUnknownExceptionHandled() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ResponseEntity<ApiResponse<Void>> responseEntity = handler.handleException(
                new RuntimeException("MCP tool execution failed"));
        ApiResponse<Void> response = responseEntity.getBody();

        Assert.assertNotNull(response);

        Assert.assertEquals(ErrorCodes.SYSTEM_ERROR, response.getCode());
        Assert.assertNotNull(response.getMessage());
        Assert.assertNotNull(response.getTraceId());
    }
}