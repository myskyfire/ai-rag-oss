package com.airag.domain.search.service;

import com.airag.domain.search.vo.SearchHitVO;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 权威源分层裁决单测：同源去重、近分破局、每源配额与留痕。 */
class SourceAuthorityArbiterTest {

    private final SourceAuthorityArbiter arbiter = new SourceAuthorityArbiter();

    private SearchHitVO hit(String itemId, double score, String sourceType, String sourceRef) {
        SearchHitVO h = new SearchHitVO(itemId, "t", "s", score);
        h.setSourceType(sourceType);
        h.setSourceRef(sourceRef);
        return h;
    }

    private KnowledgeItemEntity entity(long id, String extAttrs) {
        KnowledgeItemEntity e = new KnowledgeItemEntity();
        e.setId(id);
        e.setExtAttrs(extAttrs);
        return e;
    }

    private Map<Long, KnowledgeItemEntity> entities(long id, String extAttrs) {
        return Map.of(id, entity(id, extAttrs));
    }

    @Test
    @DisplayName("语义分差超过 tieDelta 时不干预排序：权威不压倒相关性")
    void doesNotOverrideLargeSemanticGap() {
        List<SearchHitVO> hits = List.of(
                hit("1", 0.90, "faq", "r1"),
                hit("2", 0.60, "official", "r2"));
        Map<Long, KnowledgeItemEntity> ext = entities(2L, "{\"authority\":1.0}");

        List<SearchHitVO> result = arbiter.arbitrate(hits, ext, SourceAuthorityArbiter.Options.defaults());

        assertEquals(List.of("1", "2"), result.stream().map(SearchHitVO::getItemId).toList());
        assertEquals(0.90, result.get(0).getScore());
        assertEquals(1.0, result.get(1).getMetadata().get(SourceAuthorityArbiter.META_AUTHORITY));
    }

    @Test
    @DisplayName("语义分接近且权威度差达门槛时上浮并留痕")
    void promotesNearTieByAuthority() {
        List<SearchHitVO> hits = List.of(
                hit("1", 0.80, "faq", "r1"),
                hit("2", 0.78, "official", "r2"));
        Map<Long, KnowledgeItemEntity> ext = Map.of(
                1L, entity(1L, "{\"authority\":0.2}"),
                2L, entity(2L, "{\"authority\":0.9}"));

        List<SearchHitVO> result = arbiter.arbitrate(hits, ext, SourceAuthorityArbiter.Options.defaults());

        assertEquals(List.of("2", "1"), result.stream().map(SearchHitVO::getItemId).toList());
        assertEquals(SourceAuthorityArbiter.DECISION_PROMOTED,
                result.get(0).getMetadata().get(SourceAuthorityArbiter.META_DECISION));
        assertEquals(0.9, result.get(0).getMetadata().get(SourceAuthorityArbiter.META_AUTHORITY));
        assertEquals(0.78, result.get(0).getScore(), "不修改原始得分");
    }

    @Test
    @DisplayName("近分但权威度差不足门槛时保持相关性顺序")
    void keepsOrderWhenAuthorityGapTooSmall() {
        List<SearchHitVO> hits = List.of(
                hit("1", 0.80, "faq", "r1"),
                hit("2", 0.79, "official", "r2"));
        Map<Long, KnowledgeItemEntity> ext = Map.of(
                1L, entity(1L, "{\"authority\":0.60}"),
                2L, entity(2L, "{\"authority\":0.70}"));

        List<SearchHitVO> result = arbiter.arbitrate(hits, ext, SourceAuthorityArbiter.Options.defaults());

        assertEquals(List.of("1", "2"), result.stream().map(SearchHitVO::getItemId).toList());
    }

    @Test
    @DisplayName("同源不同 itemId 副本去重：保留权威度更高者")
    void dedupesSameSourceRefAcrossItems() {
        List<SearchHitVO> hits = List.of(
                hit("1", 0.85, "feishu", "doc-A"),
                hit("2", 0.80, "feishu", "doc-A"),
                hit("3", 0.70, "feishu", "doc-B"));
        Map<Long, KnowledgeItemEntity> ext = Map.of(
                1L, entity(1L, "{\"authority\":0.3}"),
                2L, entity(2L, "{\"authority\":0.9}"));

        List<SearchHitVO> result = arbiter.arbitrate(hits, ext, SourceAuthorityArbiter.Options.defaults());

        assertEquals(List.of("2", "3"), result.stream().map(SearchHitVO::getItemId).toList());
        assertEquals(SourceAuthorityArbiter.DECISION_DEDUPED,
                result.get(0).getMetadata().get(SourceAuthorityArbiter.META_DECISION));
    }

    @Test
    @DisplayName("同一 itemId 的多个 chunk 不被当作副本去重")
    void keepsMultipleChunksOfSameItem() {
        List<SearchHitVO> hits = List.of(
                hit("1", 0.85, "feishu", "doc-A"),
                hit("1", 0.80, "feishu", "doc-A"));
        List<SearchHitVO> result = arbiter.arbitrate(hits, Map.of(), SourceAuthorityArbiter.Options.defaults());
        assertEquals(2, result.size());
        assertNull(result.get(0).getMetadata());
    }

    @Test
    @DisplayName("每源配额限制单一来源刷屏")
    void appliesPerSourceQuota() {
        List<SearchHitVO> hits = List.of(
                hit("1", 0.9, "faq", "a"),
                hit("2", 0.8, "faq", "b"),
                hit("3", 0.7, "faq", "c"),
                hit("4", 0.6, "official", "d"));
        SourceAuthorityArbiter.Options opts = new SourceAuthorityArbiter.Options(0.05D, 0.20D, 2, 3);

        List<SearchHitVO> result = arbiter.arbitrate(hits, Map.of(), opts);

        assertEquals(List.of("1", "2", "4"), result.stream().map(SearchHitVO::getItemId).toList());
    }

    @Test
    @DisplayName("空输入与缺失权威度保持稳定")
    void handlesEmptyAndMissingAuthority() {
        assertTrue(arbiter.arbitrate(List.of(), Map.of(), SourceAuthorityArbiter.Options.defaults()).isEmpty());
        List<SearchHitVO> hits = List.of(hit("1", 0.8, "faq", "a"), hit("2", 0.78, "faq", "b"));
        List<SearchHitVO> result = arbiter.arbitrate(hits, Map.of(), SourceAuthorityArbiter.Options.defaults());
        assertEquals(List.of("1", "2"), result.stream().map(SearchHitVO::getItemId).toList());
        assertNull(result.get(0).getMetadata());
    }

    @Test
    @DisplayName("读取 owner 与 authority 口径复用")
    void readsOwnerAndAuthority() {
        assertEquals("team-a", SourceAuthorityArbiter.readOwner("{\"owner\":\"team-a\",\"authority\":0.8}"));
        assertNull(SourceAuthorityArbiter.readOwner("not-json"));
        assertEquals(0.8, arbiter.readAuthority("{\"owner\":\"team-a\",\"authority\":0.8}"));
        assertNull(arbiter.readAuthority("{\"authority\":2.0}"));
    }
}
