package com.airag.application.search;

import com.airag.domain.search.dto.SearchRequest;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §12 意图档位进缓存键的回归测试。
 *
 * <p>intent 不同必须产出不同参数快照，否则 chat/web 结果会污染 kb 缓存。</p>
 */
class SearchParamsSnapshotIntentTest {

    private final SearchParamsSnapshot snapshot = new SearchParamsSnapshot();

    @Test
    void differentIntentProducesDifferentSnapshot() {
        SearchRequest kb = new SearchRequest();
        kb.setQuery("同一问题");
        kb.setIntent("kb");

        SearchRequest web = new SearchRequest();
        web.setQuery("同一问题");
        web.setIntent("web");

        SearchRequest chat = new SearchRequest();
        chat.setQuery("同一问题");
        chat.setIntent("chat");

        Map<String, Object> kbParams = snapshot.of(kb);
        Map<String, Object> webParams = snapshot.of(web);
        Map<String, Object> chatParams = snapshot.of(chat);

        assertTrue(kbParams.containsKey("intent"));
        assertEquals("kb", kbParams.get("intent"));
        assertNotEquals(kbParams, webParams, "kb 与 web 必须有不同缓存快照");
        assertNotEquals(kbParams, chatParams, "kb 与 chat 必须有不同缓存快照");
        assertNotEquals(webParams, chatParams, "web 与 chat 必须有不同缓存快照");
    }

    @Test
    void nullIntentKeepsLegacySnapshot() {
        SearchRequest a = new SearchRequest();
        a.setQuery("同一问题");
        SearchRequest b = new SearchRequest();
        b.setQuery("同一问题");
        b.setIntent(null);

        assertEquals(snapshot.of(a), snapshot.of(b), "未指定 intent 时快照与旧行为一致");
    }
}
