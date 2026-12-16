package com.airag.common.constant;

/**
 * 统一错误码常量。
 * <p>
 * 与接口设计文档（HTTP-MCP）第 6.5 节保持一致：
 * 200/400/401/403/404/409/422/429/500/502/503
 * </p>
 *
 * @author Copilot
 * @since 2026-06-24
 */
public final class ErrorCodes {

    /** 成功 */
    public static final String SUCCESS = "200";
    /** 参数错误 */
    public static final String BAD_REQUEST = "400";
    /** 未认证 */
    public static final String UNAUTHORIZED = "401";
    /** 无权限 */
    public static final String FORBIDDEN = "403";
    /** 资源不存在 */
    public static final String RESOURCE_NOT_FOUND = "404";
    /** 资源冲突（如名称已存在） */
    public static final String CONFLICT = "409";
    /** 当前状态不允许该操作 */
    public static final String UNPROCESSABLE = "422";
    /** 请求过于频繁 */
    public static final String TOO_MANY_REQUESTS = "429";
    /** 系统异常 */
    public static final String SYSTEM_ERROR = "500";
    /** 外部模型/外部系统异常 */
    public static final String BAD_GATEWAY = "502";
    /** 检索组件不可用 */
    public static final String SERVICE_UNAVAILABLE = "503";

    // ---- 兼容旧错误码（已废弃，后续逐步迁移）----
    /** @deprecated 请使用 {@link #SYSTEM_ERROR} */
    @Deprecated
    public static final String SYSTEM_EXECUTION_ERROR = "500";
    /** @deprecated 请使用 {@link #BAD_REQUEST} */
    @Deprecated
    public static final String PARAM_VALIDATION_ERROR = "400";

    /** 上传文件超过大小上限（50MB） */
    public static final String FILE_TOO_LARGE = "413";
    /** 文件类型不在白名单 */
    public static final String FILE_TYPE_NOT_ALLOWED = "415";
    /** 文件类型与扩展名不匹配（MIME/魔数校验失败） */
    public static final String FILE_TYPE_MISMATCH = "422";

    /** 模型不存在 */
    public static final String MODEL_NOT_FOUND = "MODEL_NOT_FOUND";
    /** 模型 code 重复 */
    public static final String MODEL_CODE_DUPLICATE = "MODEL_CODE_DUPLICATE";

    private ErrorCodes() {
    }
}
