package com.airag.application.webhook;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.airag.framework.config.ApiKeyResolver;
import com.airag.infrastructure.entity.WebhookSubscriptionEntity;
import com.airag.infrastructure.repository.WebhookSubscriptionRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Webhook 订阅匹配与校验逻辑单测（不依赖网络与真实 DB）。 */
@ExtendWith(MockitoExtension.class)
class WebhookSubscriptionServiceTest {

    @Mock
    private WebhookSubscriptionRepository repository;

    @Mock
    private ApiKeyResolver apiKeyResolver;

    private WebhookSubscriptionService service;

    @BeforeEach
    void setUp() {
        service = new WebhookSubscriptionService(repository, apiKeyResolver);
        lenient().when(apiKeyResolver.encrypt(any())).thenAnswer(inv -> "enc:" + inv.getArgument(0));
        lenient().when(apiKeyResolver.resolve(any())).thenAnswer(inv -> {
            String v = inv.getArgument(0);
            return v == null ? null : v.startsWith("enc:") ? v.substring(4) : v;
        });
    }

    private WebhookSubscriptionEntity entity(String id, String eventTypes, int active) {
        WebhookSubscriptionEntity e = new WebhookSubscriptionEntity();
        e.setSubscriptionId(id);
        e.setUrl("https://example.com/hook/" + id);
        e.setEventTypes(eventTypes);
        e.setIsActive(active);
        return e;
    }

    private WebhookSubscriptionService.Command cmd(String url, String eventTypes) {
        WebhookSubscriptionService.Command c = new WebhookSubscriptionService.Command();
        c.setName("test");
        c.setUrl(url);
        c.setEventTypes(eventTypes);
        return c;
    }

    // ---------- 事件类型白名单 / URL 校验 ----------

    @Test
    void createRejectsBlankUrl() {
        assertThrows(IllegalArgumentException.class, () -> service.create(null, cmd("  ", WebhookEvent.ITEM_INGESTED)));
        verify(repository, never()).insert(any());
    }

    @Test
    void createRejectsNonHttpUrl() {
        assertThrows(IllegalArgumentException.class,
                () -> service.create(null, cmd("ftp://example.com", WebhookEvent.ITEM_INGESTED)));
    }

    @Test
    void createRejectsUnknownEventType() {
        assertThrows(IllegalArgumentException.class,
                () -> service.create(null, cmd("https://example.com", "item.unknown")));
    }

    @Test
    void createNormalizesAndDeduplicatesEventTypes() {
        WebhookSubscriptionVO vo = service.create(null, cmd("https://example.com",
                WebhookEvent.ITEM_FAILED + ", " + WebhookEvent.ITEM_INGESTED + ","
                        + WebhookEvent.ITEM_INGESTED));
        ArgumentCaptor<WebhookSubscriptionEntity> cap = ArgumentCaptor.forClass(WebhookSubscriptionEntity.class);
        verify(repository).insert(cap.capture());
        assertEquals(WebhookEvent.ITEM_FAILED + "," + WebhookEvent.ITEM_INGESTED,
                cap.getValue().getEventTypes(), "应按输入顺序去重归一");
        assertNotNull(vo.getSubscriptionId());
    }

    @Test
    void createWildcardOverridesSpecificTypes() {
        service.create(null, cmd("https://example.com",
                WebhookEvent.ITEM_INGESTED + ",*"));
        ArgumentCaptor<WebhookSubscriptionEntity> cap = ArgumentCaptor.forClass(WebhookSubscriptionEntity.class);
        verify(repository).insert(cap.capture());
        assertEquals("*", cap.getValue().getEventTypes(), "* 应覆盖并清空其他类型");
    }

    @Test
    void createEncryptsSecretAndListNeverLeaksPlaintext() {
        WebhookSubscriptionService.Command c = cmd("https://example.com", WebhookEvent.ITEM_INGESTED);
        c.setSecret("s3cr3t");
        service.create(null, c);
        ArgumentCaptor<WebhookSubscriptionEntity> cap = ArgumentCaptor.forClass(WebhookSubscriptionEntity.class);
        verify(repository).insert(cap.capture());
        assertEquals("enc:s3cr3t", cap.getValue().getSecretCipher());

        when(repository.findByTeam(null)).thenReturn(List.of(cap.getValue()));
        WebhookSubscriptionVO vo = service.list(null).get(0);
        assertTrue(vo.isSecretConfigured(), "应回显是否已配置密钥");
        assertFalse(String.valueOf(vo).contains("s3cr3t"), "VO 不得包含密钥明文");
    }

    // ---------- 事件匹配 ----------

    @Test
    void targetsForMatchesWildcardAndExactButSkipsInactive() {
        when(repository.findActive()).thenReturn(List.of(
                entity("wildcard", "*", 1),
                entity("exact", WebhookEvent.ITEM_FAILED, 1),
                entity("other", WebhookEvent.REVIEW_APPROVED, 1)));

        List<WebhookSubscriptionService.DeliveryTarget> targets = service.targetsFor(WebhookEvent.ITEM_FAILED);
        assertEquals(2, targets.size());
        assertTrue(targets.stream().anyMatch(t -> "wildcard".equals(t.subscriptionId())));
        assertTrue(targets.stream().anyMatch(t -> "exact".equals(t.subscriptionId())));
        assertTrue(targets.stream().noneMatch(t -> "other".equals(t.subscriptionId())));
    }

    @Test
    void targetsForReturnsEmptyWhenNoMatch() {
        when(repository.findActive()).thenReturn(List.of(entity("only-review", WebhookEvent.REVIEW_APPROVED, 1)));
        assertTrue(service.targetsFor(WebhookEvent.TASK_DEAD_LETTER).isEmpty());
    }

    @Test
    void targetsForDecryptsSecretAndClampsAttempts() {
        WebhookSubscriptionEntity e = entity("s", WebhookEvent.ITEM_INGESTED, 1);
        e.setSecretCipher("enc:k");
        e.setMaxAttempts(99);
        when(repository.findActive()).thenReturn(List.of(e));
        WebhookSubscriptionService.DeliveryTarget t = service.targetsFor(WebhookEvent.ITEM_INGESTED).get(0);
        assertEquals("k", t.secret());
        assertEquals(10, t.maxAttempts(), "重试次数上限应被钳制到 10");

        e.setMaxAttempts(-3);
        assertEquals(1, service.targetsFor(WebhookEvent.ITEM_INGESTED).get(0).maxAttempts());
    }

    @Test
    void targetByIdReturnsNullWhenMissing() {
        when(repository.findBySubscriptionIdAndTeam("missing", null)).thenReturn(null);
        assertNull(service.targetById(null, "missing"));
    }

    // ---------- WebhookEvent ----------

    @Test
    void eventRejectsBlankType() {
        assertThrows(IllegalArgumentException.class, () -> new WebhookEvent(" ", Map.of()));
    }

    @Test
    void eventDefensivelyCopiesPayload() {
        Map<String, Object> src = new LinkedHashMap<>();
        src.put("k", "v");
        WebhookEvent event = new WebhookEvent(WebhookEvent.ITEM_INGESTED, src);
        src.put("k", "mutated");
        assertEquals("v", event.getPayload().get("k"));
        assertNotNull(event.getEventId());
        assertNotNull(event.getOccurredAt());
    }
}
