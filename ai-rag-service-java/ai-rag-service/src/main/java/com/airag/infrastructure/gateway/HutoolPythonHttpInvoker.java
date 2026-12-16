package com.airag.infrastructure.gateway;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.trace.TraceIdHolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Java → Python HTTP 调用执行器（JDK 21 HttpClient 长连接池版）。
 *
 * <p>变更（2026-12-16）：V1 基于 Hutool {@code HttpRequest.post()} 每次调用新建连接，
 * 每次都付 TCP 三次握手（跨机还有 TLS 握手）；V2 改为 JDK 21 {@link HttpClient} 单例，
 * 内置 keep-alive 连接池，连续调用同一 Python 服务时复用 TCP 连接。</p>
 *
 * <p>HTTP/2 设为首选（{@link HttpClient.Version#HTTP_2}）：明文 http 场景若 Python 侧
 * 不支持 h2c 升级会自动回退 HTTP/1.1，连接复用收益在两种协议下都成立，
 * 不需要 Python 侧做任何改造，JSON 契约零改动。</p>
 *
 * <p>类名保留 {@code HutoolPythonHttpInvoker} 以兼容现有 bean 注入与单测
 * （{@code HutoolPythonHttpInvokerSanitizeTest} 按类名反射调用 {@code convert}）；
 * Hutool 仍用于 JSON 解析与归一化，仅传输层替换。</p>
 *
 * @author Copilot
 * @since 2026-06-23
 */
@Component
public class HutoolPythonHttpInvoker implements PythonHttpInvoker {

    private static final Logger log = LoggerFactory.getLogger(HutoolPythonHttpInvoker.class);

    /**
     * 单例 HttpClient：线程安全且内置连接池，必须全局复用，
     * 每个请求实例 {@link HttpRequest} 才是每次调用新建的轻量对象。
     */
    private final HttpClient httpClient;

    @Value("${rag.auth.cross-system.sys-id:}")
    private String gwSysId;

    @Value("${rag.auth.cross-system.access-key-secret:}")
    private String gwAccessKeySecret;

    public HutoolPythonHttpInvoker() {
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .connectTimeout(Duration.ofMillis(1000))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public Map<String, Object> postJson(String url, Map<String, Object> payload, int timeoutMs) {
        try {
            String json = JSONUtil.toJsonStr(payload);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(Math.max(1, timeoutMs)))
                    .header("Content-Type", "application/json")
                    .header("sysid", nullToEmpty(gwSysId))
                    .header("sign-server-auth", buildGwAuthToken(gwSysId, gwAccessKeySecret))
                    .header("X-Trace-Id", nullToEmpty(TraceIdHolder.getOrCreate()))
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();

            // send() 为同步阻塞，与 V1 Hutool 行为一致；连接由 HttpClient 内部池复用
            HttpResponse<String> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String errorBody = response.body();
                log.warn("[Python] 非 2xx 响应: status={}, body={}", response.statusCode(), errorBody);
                throw new BizException(ErrorCodes.SYSTEM_ERROR,
                        String.format("Python 服务返回异常状态码: %d", response.statusCode()));
            }

            String responseBody = response.body();
            if (responseBody == null || responseBody.isEmpty()) {
                log.warn("[Python] 响应体为空: url={}", url);
                throw new BizException(ErrorCodes.SYSTEM_ERROR, "Python 响应体为空");
            }

            JSONObject jsonObject = JSONUtil.parseObj(responseBody);
            return sanitize(jsonObject);

        } catch (BizException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("[Python] 调用被中断: url={}", url, e);
            throw new BizException(ErrorCodes.SYSTEM_ERROR, "Python 服务调用被中断");
        } catch (IOException e) {
            log.warn("[Python] 网络异常: url={}", url, e);
            throw new BizException(ErrorCodes.SYSTEM_ERROR, "Python 服务调用失败");
        } catch (Exception e) {
            log.warn("[Python] 调用异常: url={}", url, e);
            throw new BizException(ErrorCodes.SYSTEM_ERROR, "Python 服务调用失败");
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /**
     * 递归把 Hutool JSON 结构转换为纯 JDK 类型（String/Boolean/Number/Map/List），
     * 并将 JSONNull 归一为 Java null，避免 Jackson 序列化 JSONNull 时因无属性而抛异常。
     */
    private Map<String, Object> sanitize(cn.hutool.json.JSONObject jsonObject) {
        Object converted = convert(jsonObject);
        if (converted instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = (Map<String, Object>) converted;
            return map;
        }
        Map<String, Object> empty = new LinkedHashMap<>();
        empty.put("value", converted);
        return empty;
    }

    private Object convert(Object value) {
        if (value == null || value instanceof cn.hutool.json.JSONNull) {
            return null;
        }
        if (value instanceof cn.hutool.json.JSONObject) {
            Map<String, Object> map = new LinkedHashMap<>();
            cn.hutool.json.JSONObject object = (cn.hutool.json.JSONObject) value;
            for (Map.Entry<String, Object> entry : object.entrySet()) {
                map.put(entry.getKey(), convert(entry.getValue()));
            }
            return map;
        }
        if (value instanceof cn.hutool.json.JSONArray) {
            List<Object> list = new ArrayList<>();
            cn.hutool.json.JSONArray array = (cn.hutool.json.JSONArray) value;
            for (Object element : array) {
                list.add(convert(element));
            }
            return list;
        }
        if (value instanceof CharSequence || value instanceof Number
                || value instanceof Boolean || value instanceof Character) {
            return value;
        }
        return String.valueOf(value);
    }

    /**
     * 生成服务间网关鉴权 token，算法与前端 rj-server-auth-token 一致。
     * 格式: ${sysId}|${timestamp}|${MD5(sysId + timestamp + accessKeySecret).toUpperCase()}
     */
    private String buildGwAuthToken(String sysId, String accessKeySecret) {
        if (sysId == null || sysId.isEmpty() || accessKeySecret == null || accessKeySecret.isEmpty()) {
            return "";
        }
        String timestamp = String.valueOf(System.currentTimeMillis());
        String raw = sysId + timestamp + accessKeySecret;
        return sysId + "|" + timestamp + "|" + md5Upper(raw);
    }

    private static String md5Upper(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(input.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString().toUpperCase();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
