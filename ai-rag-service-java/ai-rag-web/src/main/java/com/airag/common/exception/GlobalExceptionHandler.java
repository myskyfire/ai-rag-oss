package com.airag.common.exception;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 全局异常处理器。
 * <p>
 * 优先级设为 {@code HIGHEST_PRECEDENCE + 1}：既仍早于外部框架的
 * {@code RJGlobalDefaultExceptionHandler}（避免 MCP SSE 端点
 * （Content-Type: text/event-stream）中的异常被框架 handler 捕获后尝试
 * 写入 {@code RemoteResult} JSON 而导致 HttpMessageNotWritableException），
 * 又把最高位让给 {@code SaTokenExceptionHandler}，保证未登录/无权限
 * 异常按 401/403 语义返回，而不是被本类的 {@code Exception} 兜底吞成 500。
 * </p>
 *
 * @author Copilot
 * @since 2026-06-23
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /**
     * 保留携带状态码的业务异常的真实 HTTP 语义。
     *
     * <p>与普通业务异常统一返回 HTTP 200 不同，本处理器用于幂等冲突等调用方必须区分的场景，
     * 在维持 {@link ApiResponse} 错误包络的同时返回例如 {@code 409} 的实际状态码。</p>
     *
     * @param exception 携带业务码和 HTTP 状态的异常
     * @return 保留 HTTP 状态的统一错误响应
     */
    @ExceptionHandler(HttpStatusBizException.class)
    public ResponseEntity<ApiResponse<Void>> handleHttpStatusBizException(HttpStatusBizException exception) {
        return ResponseEntity.status(exception.getStatusCode())
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail(exception.getCode(), exception.getMessage(), TraceIdHolder.getOrCreate()));
    }

    /**
     * 处理业务异常。
     *
     * @param exception 业务异常
     * @return 统一错误响应
     */
    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Void>> handleBizException(BizException exception) {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail(exception.getCode(), exception.getMessage(), TraceIdHolder.getOrCreate()));
    }

    /**
     * 处理参数校验异常。
     *
     * <p>覆盖三类：请求体校验（MethodArgumentNotValid/BindException）、
     * 约束与非法实参（ConstraintViolation/IllegalArgumentException）、
     * 以及 Spring MVC 绑定阶段的参数缺失/类型不匹配/请求体 JSON 解析失败
     * （MissingServletRequestParameter/MethodArgumentTypeMismatch/HttpMessageNotReadable）。
     * 后三者此前落入兜底 handler 被误报为 500，实际应返回 400。</p>
     *
     * @param exception 参数校验异常
     * @return 统一错误响应
     */
    @ExceptionHandler({MethodArgumentNotValidException.class, BindException.class, ConstraintViolationException.class,
            IllegalArgumentException.class, MissingServletRequestParameterException.class,
            MethodArgumentTypeMismatchException.class, HttpMessageNotReadableException.class,
            HandlerMethodValidationException.class})
    public ResponseEntity<ApiResponse<Void>> handleValidationException(Exception exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail(ErrorCodes.PARAM_VALIDATION_ERROR, "Request validation failed", TraceIdHolder.getOrCreate()));
    }

    /**
     * 路径不存在：返回 404，而不是被兜底吞成 500。
     *
     * <p>Spring 6.1+ / Boot 4 在未匹配到 Controller 时抛出
     * {@link NoResourceFoundException}（静态资源亦无匹配），此前落入
     * {@code Exception} 兜底，调用方误以为服务端内部错误。</p>
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoResourceFound(NoResourceFoundException exception) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail(ErrorCodes.RESOURCE_NOT_FOUND, "请求的接口不存在", TraceIdHolder.getOrCreate()));
    }

    /**
     * HTTP 方法不支持：返回 405，而不是 500。
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException exception) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail("405", "不支持的请求方法: " + exception.getMethod(), TraceIdHolder.getOrCreate()));
    }

    /**
     * Content-Type 不支持：返回 415，而不是 500。
     *
     * <p>例如向 multipart 上传端点发送 application/json 时，映射阶段即抛出本异常。</p>
     */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException exception) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail("415", "不支持的 Content-Type", TraceIdHolder.getOrCreate()));
    }

    /**
     * 保留控制器显式声明的 HTTP 状态，供服务间回调客户端准确决定是否重试。
     *
     * @param exception 携带 HTTP 状态的异常
     * @return 与异常状态一致的统一错误响应
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiResponse<Void>> handleResponseStatusException(ResponseStatusException exception) {
        HttpStatus status = HttpStatus.valueOf(exception.getStatusCode().value());
        String message = exception.getReason() == null ? "请求处理失败" : exception.getReason();
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail(String.valueOf(status.value()), message, TraceIdHolder.getOrCreate()));
    }

    /**
     * 处理数据库唯一键冲突（并发竞态的兜底防线）。
     *
     * <p>业务层已做前置查重（如上传按内容 MD5 幂等），但两个并发请求可能同时查重落空、
     * 同时插入，此时由 DB 唯一索引决出胜负，失败方抛本异常。转成 409 冲突提示，
     * 避免把原始 SQL 完整性错误暴露成 500。调用方可据此重试或改为查询已有资源。</p>
     */
    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ApiResponse<Void>> handleDuplicateKeyException(DuplicateKeyException exception) {
        log.warn("唯一键冲突: {}", exception.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail(ErrorCodes.CONFLICT, "资源已存在，请勿重复提交", TraceIdHolder.getOrCreate()));
    }

    /**
     * 兜底处理所有未分类异常，防止异常落到外部框架的 {@code RJGlobalDefaultExceptionHandler}。
     *
     * <p>主要场景：MCP SSE 端点（text/event-stream）中 Tool/Resource 方法抛出的异常，
     * 若由框架 handler 处理会尝试将 {@code RemoteResult} 写入 SSE 流导致
     * {@code HttpMessageNotWritableException}，掩盖真正的根因异常。</p>
     *
     * @param exception 原始异常
     * @return 统一错误响应
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleException(Exception exception) {
        log.error("系统异常: {}", exception.getMessage(), exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail(ErrorCodes.SYSTEM_ERROR, "系统内部异常，请联系管理员", TraceIdHolder.getOrCreate()));
    }
}
