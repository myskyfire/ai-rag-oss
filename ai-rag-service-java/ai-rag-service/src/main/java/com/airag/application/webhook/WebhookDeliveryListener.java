package com.airag.application.webhook;

import cn.hutool.json.JSONUtil;
import com.airag.application.webhook.WebhookSubscriptionService.DeliveryTarget;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.infrastructure.entity.WebhookDeadLetterEntity;
import com.airag.infrastructure.repository.WebhookDeadLetterRepository;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import jakarta.annotation.PostConstruct;

/**
 * 出站 Webhook 投递监听器（核心）。
 *
 * <p>接收 {@link WebhookEvent}，异步匹配订阅端点，HMAC-SHA256 签名后 POST 投递，
 * 失败按指数退避重试，重试耗尽落死信表。全链路"旁路失败不阻断主流程"：</p>
 * <ul>
 *   <li>用独立 daemon 线程池异步执行，不占用 Servlet/业务线程；</li>
 *   <li>单个订阅失败只记日志 + 落死信，不影响其它订阅与业务节点；</li>
 *   <li>签名密钥经 {@link ApiKeyResolver} 解密，明文不出现在日志。</li>
 * </ul>
 *
 * <p>请求头约定：{@code X-Webhook-Event}（事件类型）、{@code X-Webhook-Delivery}（事件ID，幂等键）、
 * {@code X-Webhook-Timestamp}（Unix 秒）、{@code X-Webhook-Signature}（sha256=HMAC）。</p>
 */
@Component
public class WebhookDeliveryListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(WebhookDeliveryListener.class);
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static final String SIG_HEADER = "X-Webhook-Signature";
    private static final String EVENT_HEADER = "X-Webhook-Event";
    private static final String DELIVERY_HEADER = "X-Webhook-Delivery";
    private static final String TS_HEADER = "X-Webhook-Timestamp";

    private final WebhookSubscriptionService subscriptionService;
    private final WebhookDeadLetterRepository deadLetterRepository;
    private final ApiKeyResolver apiKeyResolver;

    @Value("${rag.webhook.connect-timeout-ms:3000}")
    private int connectTimeoutMs;
    @Value("${rag.webhook.read-timeout-ms:5000}")
    private int readTimeoutMs;
    @Value("${rag.webhook.retry-base-ms:500}")
    private long retryBaseMs;
    @Value("${rag.webhook.retry-max-ms:10000}")
    private long retryMaxMs;

    private volatile OkHttpClient httpClient;
    /** daemon 线程池：不阻塞 JVM 退出。 */
    private final ExecutorService deliveryExecutor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "webhook-delivery");
        t.setDaemon(true);
        return t;
    });

    public WebhookDeliveryListener(WebhookSubscriptionService subscriptionService,
                                   WebhookDeadLetterRepository deadLetterRepository,
                                   ApiKeyResolver apiKeyResolver) {
        this.subscriptionService = subscriptionService;
        this.deadLetterRepository = deadLetterRepository;
        this.apiKeyResolver = apiKeyResolver;
    }

    /** @Value 注入完成后再构建 HTTP 客户端，使超时配置生效。 */
    @PostConstruct
    public void init() {
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(Math.max(1, connectTimeoutMs), TimeUnit.MILLISECONDS)
                .readTimeout(Math.max(1, readTimeoutMs), TimeUnit.MILLISECONDS)
                .writeTimeout(Math.max(1, readTimeoutMs), TimeUnit.MILLISECONDS)
                .build();
    }

    /** 事件入口：Spring 同步发布，这里把实际投递交给异步线程池，立即返回。 */
    @EventListener
    public void onEvent(WebhookEvent event) {
        List<DeliveryTarget> targets;
        try {
            targets = subscriptionService.targetsFor(event.getType());
        } catch (Exception e) {
            LOGGER.warn("【Webhook】查询订阅失败（已降级）| type={} | msg={}", event.getType(), e.getMessage());
            return;
        }
        if (targets.isEmpty()) {
            return;
        }
        for (DeliveryTarget target : targets) {
            DeliveryTarget captured = target;
            deliveryExecutor.submit(() -> deliverSafely(event, captured));
        }
    }

    /**
     * 管理页"测试投递"：对指定订阅同步发一条样例事件，返回 HTTP 结果。
     * 不写投递状态、不落死信，仅验证端点连通性与签名是否被正确接收。
     */
    public Map<String, Object> testDeliver(DeliveryTarget target) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", "这是一条来自 AI-RAG 的 Webhook 测试事件");
        data.put("source", "webhook-management");
        WebhookEvent event = new WebhookEvent(WebhookEvent.ITEM_INGESTED, data);
        Map<String, Object> result = new LinkedHashMap<>();
        try {
            int code = post(target, event, buildBody(event));
            result.put("status", code >= 200 && code < 300 ? "delivered" : "failed");
            result.put("httpStatus", code);
        } catch (Exception e) {
            result.put("status", "failed");
            result.put("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        return result;
    }

    private void deliverSafely(WebhookEvent event, DeliveryTarget target) {
        String body = buildBody(event);
        int maxAttempts = Math.max(1, target.maxAttempts());
        String lastError = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                int code = post(target, event, body);
                if (code >= 200 && code < 300) {
                    subscriptionService.updateStatus(target.subscriptionId(), "delivered", null, true);
                    LOGGER.info("【Webhook】投递成功 | subscription={} | event={} | attempt={} | status={}",
                            target.subscriptionId(), event.getType(), attempt, code);
                    return;
                }
                lastError = "HTTP " + code;
            } catch (Exception e) {
                lastError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            if (attempt < maxAttempts) {
                sleep(backoff(attempt));
            }
        }
        // 重试耗尽：更新状态 + 落死信
        subscriptionService.updateStatus(target.subscriptionId(), "failed", lastError, false);
        recordDeadLetter(event, target, maxAttempts, lastError, body);
        LOGGER.warn("【Webhook】投递失败（重试耗尽，已落死信）| subscription={} | event={} | attempts={} | error={}",
                target.subscriptionId(), event.getType(), maxAttempts, lastError);
    }

    private int post(DeliveryTarget target, WebhookEvent event, String body) throws Exception {
        long ts = System.currentTimeMillis() / 1000;
        String signedPayload = ts + "." + body;
        Request.Builder builder = new Request.Builder()
                .url(target.url())
                .header(EVENT_HEADER, event.getType())
                .header(DELIVERY_HEADER, event.getEventId())
                .header(TS_HEADER, String.valueOf(ts))
                .post(RequestBody.create(body, JSON));
        if (target.secret() != null && !target.secret().isBlank()) {
            builder.header(SIG_HEADER, "sha256=" + hmacSha256(target.secret(), signedPayload));
        }
        try (Response response = httpClient.newCall(builder.build()).execute()) {
            return response.code();
        }
    }

    private void recordDeadLetter(WebhookEvent event, DeliveryTarget target,
                                  int attempts, String lastError, String body) {
        try {
            WebhookDeadLetterEntity dl = new WebhookDeadLetterEntity();
            dl.setSubscriptionId(target.subscriptionId());
            dl.setTeamId(target.teamId());
            dl.setEventId(event.getEventId());
            dl.setEventType(event.getType());
            dl.setUrl(maskUrl(target.url()));
            dl.setAttempts(attempts);
            dl.setLastError(lastError == null ? null : truncate(lastError, 512));
            dl.setPayloadJson(truncate(body, 4000));
            deadLetterRepository.recordIfAbsent(dl);
        } catch (Exception e) {
            LOGGER.warn("【Webhook】死信写入失败 | event={} | msg={}", event.getEventId(), e.getMessage());
        }
    }

    private String buildBody(WebhookEvent event) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", event.getEventId());
        envelope.put("type", event.getType());
        envelope.put("occurredAt", event.getOccurredAt().toString());
        envelope.put("data", event.getPayload());
        return JSONUtil.toJsonStr(envelope);
    }

    /** 指数退避：base * 2^(n-1)，封顶 maxMs。 */
    private long backoff(int attempt) {
        long delay = retryBaseMs;
        for (int i = 1; i < attempt && delay < retryMaxMs; i++) {
            delay = Math.min(retryMaxMs, delay * 2);
        }
        return delay;
    }

    private void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private String hmacSha256(String secret, String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] bytes = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }

    private static String maskUrl(String url) {
        if (url == null) {
            return "";
        }
        // 去掉 query 中可能的 token，避免密钥随死信外泄
        int q = url.indexOf('?');
        return q < 0 ? url : url.substring(0, q) + "?<redacted>";
    }

    private static String truncate(String s, int max) {
        return s != null && s.length() > max ? s.substring(0, max) : s;
    }

    /** Spring 容器关闭时释放线程池与 HTTP 客户端连接。 */
    public void shutdown() {
        deliveryExecutor.shutdownNow();
        if (httpClient != null) {
            httpClient.dispatcher().executorService().shutdown();
            httpClient.connectionPool().evictAll();
        }
    }
}
