package com.airag.framework.base;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 请求上下文（ThreadLocal 承载）。
 *
 * <p>承载当前请求的用户标识、用户名与认证标识，供各层按需读取。</p>
 *
 * <h3>生命周期</h3>
 * <ul>
 *   <li>由 {@code AuthContextFilter} 在请求进入时创建并绑定到当前线程，</li>
 *   <li>请求结束时务必调用 {@link #clear()} 释放 ThreadLocal，避免线程池串号。</li>
 * </ul>
 *
 * <h3>取值优先级</h3>
 * 用户身份优先从 {@link HttpServletRequest} 属性读取（由鉴权 Filter 写入），
 * 属性不存在时回落到 ThreadLocal 中已绑定的上下文。
 *
 * @since 1.0.0
 */
public final class RequestContext {

    private static final ThreadLocal<RequestContext> HOLDER = new ThreadLocal<>();

    /** 请求属性名：当前登录用户 ID */
    public static final String ATTR_USER_ID = "RAG_CTX_USER_ID";
    /** 请求属性名：当前登录用户名 */
    public static final String ATTR_USER_NAME = "RAG_CTX_USER_NAME";

    private String userId;
    private String userName;
    private String tenantId;
    private String traceId;

    private RequestContext() {
    }

    /**
     * 获取当前线程绑定的上下文；不存在时创建一个新的并绑定。
     *
     * <p>行为与原框架一致：调用方无需判空即可直接 set/get。</p>
     */
    public static RequestContext getCurrentContext() {
        RequestContext ctx = HOLDER.get();
        if (ctx == null) {
            ctx = new RequestContext();
            // 若当前处于 Spring MVC 请求线程，尝试从请求属性回填身份
            ctx.fillFromRequestAttributes();
            HOLDER.set(ctx);
        }
        return ctx;
    }

    /**
     * 获取当前线程绑定的上下文，不存在时返回 {@code null}（不做创建）。
     */
    public static RequestContext peek() {
        return HOLDER.get();
    }

    /** 清空当前线程上下文，必须在 finally 中调用。 */
    public static void clear() {
        HOLDER.remove();
    }

    /** 从 Spring 的 RequestContextHolder 读取请求属性回填身份。 */
    private void fillFromRequestAttributes() {
        try {
            ServletRequestAttributes attrs =
                    (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attrs == null) {
                return;
            }
            HttpServletRequest request = attrs.getRequest();
            Object uid = request.getAttribute(ATTR_USER_ID);
            if (uid != null) {
                this.userId = String.valueOf(uid);
            }
            Object uname = request.getAttribute(ATTR_USER_NAME);
            if (uname != null) {
                this.userName = String.valueOf(uname);
            }
        } catch (Exception ignored) {
            // 非 Web 线程（如异步任务）无请求上下文，忽略即可
        }
    }

    // ── Getter / Setter ────────────────────────────────────────────

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getUserName() {
        return userName;
    }

    public void setUserName(String userName) {
        this.userName = userName;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    /** 判断上下文是否持有有效用户身份。 */
    public boolean hasUser() {
        return userId != null && !userId.isEmpty() && !"null".equals(userId) && !"0".equals(userId);
    }
}
