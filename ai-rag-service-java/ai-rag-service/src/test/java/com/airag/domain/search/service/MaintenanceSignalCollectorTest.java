package com.airag.domain.search.service;

import com.airag.domain.search.vo.SearchHitVO;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 查询期知识维护信号采集单测：新鲜度 + 轻量冲突线索。 */
class MaintenanceSignalCollectorTest {

    private final MaintenanceSignalCollector collector = new MaintenanceSignalCollector();

    private SearchHitVO hit(String itemId, String title, String snippet) {
        SearchHitVO h = new SearchHitVO(itemId, title, snippet, 0.9);
        h.setKbId("10");
        h.setStaleness("FRESH");
        return h;
    }

    private KnowledgeItemEntity entity(long id, String extAttrs) {
        KnowledgeItemEntity e = new KnowledgeItemEntity();
        e.setId(id);
        e.setExtAttrs(extAttrs);
        return e;
    }

    @Test
    @DisplayName("STALE 与 AGING 分别产出过期与临近到期信号，FRESH 不产出")
    void collectsFreshnessSignals() {
        SearchHitVO stale = hit("1", "旧制度", "s");
        stale.setStaleness("STALE");
        stale.setStalenessWarning("该知识已创建 900 天，可信度已衰减至 10%，建议更新");
        SearchHitVO aging = hit("2", "待复核制度", "s");
        aging.setStaleness("AGING");
        aging.setStalenessWarning("该知识已创建 400 天，可信度已衰减至 40%，建议关注");
        SearchHitVO fresh = hit("3", "新制度", "s");

        List<KnowledgeMaintenanceSignal> signals = collector.collect(
                List.of(stale, aging, fresh), Map.of(), MaintenanceSignalCollector.Options.defaults());

        assertEquals(2, signals.size());
        assertEquals(KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_STALE, signals.get(0).issueType());
        assertEquals(1L, signals.get(0).itemId());
        assertEquals(10L, signals.get(0).kbId());
        assertEquals(KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_AGING, signals.get(1).issueType());
        assertEquals("旧制度", signals.get(0).evidence(), "只含标题，不携带正文");
    }

    @Test
    @DisplayName("关闭 AGING 开关时只报 STALE")
    void canDisableAgingSignal() {
        SearchHitVO stale = hit("1", "旧制度", "s");
        stale.setStaleness("STALE");
        SearchHitVO aging = hit("2", "待复核", "s");
        aging.setStaleness("AGING");

        List<KnowledgeMaintenanceSignal> signals = collector.collect(
                List.of(stale, aging), Map.of(),
                new MaintenanceSignalCollector.Options(false, 0.15D, 10));

        assertEquals(1, signals.size());
        assertEquals(KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_STALE, signals.get(0).issueType());
    }

    @Test
    @DisplayName("受控关系 conflictsWith 双方都在命中集合时产出冲突信号且去重")
    void collectsDeclaredConflict() {
        List<SearchHitVO> hits = List.of(hit("1", "制度A", "s"), hit("2", "制度B", "s"));
        Map<Long, KnowledgeItemEntity> ext = Map.of(
                1L, entity(1L, "{\"conflictsWith\":[2]}"),
                2L, entity(2L, "{\"conflictsWith\":[1]}"));

        List<KnowledgeMaintenanceSignal> signals = collector.collect(
                hits, ext, MaintenanceSignalCollector.Options.defaults());

        assertEquals(1, signals.size());
        assertEquals(KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_CONFLICT, signals.get(0).issueType());
        assertEquals(1L, signals.get(0).itemId());
        assertEquals(2L, signals.get(0).relatedItemId());
    }

    @Test
    @DisplayName("同关键词同单位不同数值且同级权威时产出断言冲突")
    void collectsAssertionConflictAmongEqualAuthority() {
        List<SearchHitVO> hits = List.of(
                hit("1", "退款规则", "退款有效期为 30 天"),
                hit("2", "退款说明", "退款有效期为 90 天"));

        List<KnowledgeMaintenanceSignal> signals = collector.collect(
                hits, Map.of(), MaintenanceSignalCollector.Options.defaults());

        assertEquals(1, signals.size());
        assertEquals(KnowledgeMaintenanceSignal.TYPE_KNOWLEDGE_CONFLICT, signals.get(0).issueType());
        assertEquals("退款有效期: 30天 vs 90天", signals.get(0).evidence());
    }

    @Test
    @DisplayName("权威度差距超过门槛时不报断言冲突（按权威源裁决）")
    void skipsAssertionConflictWhenAuthorityDiffers() {
        List<SearchHitVO> hits = List.of(
                hit("1", "退款规则", "退款有效期为 30 天"),
                hit("2", "退款说明", "退款有效期为 90 天"));
        Map<Long, KnowledgeItemEntity> ext = Map.of(
                1L, entity(1L, "{\"authority\":0.95}"),
                2L, entity(2L, "{\"authority\":0.20}"));

        List<KnowledgeMaintenanceSignal> signals = collector.collect(
                hits, ext, MaintenanceSignalCollector.Options.defaults());

        assertTrue(signals.isEmpty());
    }

    @Test
    @DisplayName("数值相同不误报冲突")
    void doesNotReportSameValue() {
        List<SearchHitVO> hits = List.of(
                hit("1", "退款规则", "退款有效期为 30 天"),
                hit("2", "退款说明", "退款有效期为 30 天"));
        assertTrue(collector.collect(hits, Map.of(), MaintenanceSignalCollector.Options.defaults()).isEmpty());
    }

    @Test
    @DisplayName("信号条数受上限约束")
    void respectsMaxSignals() {
        SearchHitVO a = hit("1", "A", "s");
        a.setStaleness("STALE");
        SearchHitVO b = hit("2", "B", "s");
        b.setStaleness("STALE");
        List<KnowledgeMaintenanceSignal> signals = collector.collect(
                List.of(a, b), Map.of(), new MaintenanceSignalCollector.Options(true, 0.15D, 1));
        assertEquals(1, signals.size());
    }
}
