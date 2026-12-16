package com.airag.common.audit;

import jakarta.servlet.http.HttpServletRequest;
import java.util.regex.Pattern;
import org.springframework.web.servlet.HandlerMapping;

/**
 * 归一化路由模板解析器（G1 拒绝记录防灌水）。
 *
 * <p>把具体请求路径归一成模板，使 {@code /rag/kbs/123} 与 {@code /rag/kbs/456}
 * 收敛到同一个 {@code /rag/kbs/{id}}，作为拒绝去重键的一部分，防止探测不同 ID
 * 时每条都单独落库灌水。</p>
 *
 * <p>优先取 Spring MVC 在处理器匹配后写入的 {@code bestMatchingPattern}；
 * 若鉴权在 Filter 层就拒绝（未进入 DispatcherServlet，无该属性），则按路径段兜底归一化：</p>
 * <ul>
 *   <li>纯数字段 → {@code {id}}</li>
 *   <li>标准 UUID 段 → {@code {uuid}}</li>
 * </ul>
 *
 * <p>只输出模板，绝不输出 query 或原始 URL 中的业务标识。</p>
 */
public final class RouteTemplateResolver {

    private static final Pattern UUID = Pattern.compile(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final Pattern DIGITS = Pattern.compile("^\\d+$");

    private RouteTemplateResolver() {
    }

    /** 解析归一化模板；任何异常都降级为常量占位，不抛出、不阻断审计调用方。 */
    public static String resolve(HttpServletRequest request) {
        try {
            Object best = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            if (best instanceof String s && !s.isBlank()) {
                return s;
            }
        } catch (Exception ignored) {
            // 降级到路径段归一化
        }
        String uri = request.getRequestURI();
        if (uri == null || uri.isBlank()) {
            return "unknown";
        }
        return normalize(uri);
    }

    /** 按路径段归一化：数字段与 UUID 段替换为占位符，保留其余文字段。 */
    public static String normalize(String path) {
        if (path == null || path.isBlank()) {
            return "unknown";
        }
        String clean = path;
        int q = clean.indexOf('?');
        if (q >= 0) {
            clean = clean.substring(0, q);
        }
        String[] segs = clean.split("/");
        StringBuilder sb = new StringBuilder(clean.length() + 16);
        for (String seg : segs) {
            if (seg.isEmpty()) {
                continue;
            }
            sb.append('/');
            if (DIGITS.matcher(seg).matches()) {
                sb.append("{id}");
            } else if (UUID.matcher(seg).matches()) {
                sb.append("{uuid}");
            } else {
                sb.append(seg);
            }
        }
        return sb.length() == 0 ? "/" : sb.toString();
    }
}
