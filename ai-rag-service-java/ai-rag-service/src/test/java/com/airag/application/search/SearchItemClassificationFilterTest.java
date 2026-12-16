package com.airag.application.search;

import com.airag.domain.permission.ClassificationLevel;
import com.airag.domain.search.vo.SearchHitVO;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 文档级密级过滤单测（v2.2）：等级比较、命中过滤、FAQ 保留、缺省容错。
 */
class SearchItemClassificationFilterTest {

    private static SearchHitVO hit(String itemId) {
        SearchHitVO h = new SearchHitVO();
        h.setItemId(itemId);
        return h;
    }

    @Test
    @DisplayName("等级序号递增：normal < sensitive < restricted")
    void levelRanks() {
        assertTrue(ClassificationLevel.NORMAL.getRank() < ClassificationLevel.SENSITIVE.getRank());
        assertTrue(ClassificationLevel.SENSITIVE.getRank() < ClassificationLevel.RESTRICTED.getRank());
    }

    @Test
    @DisplayName("未知/空值回退 normal，不误伤")
    void unknownFallsBackToNormal() {
        assertEquals(ClassificationLevel.NORMAL, ClassificationLevel.fromCode(null));
        assertEquals(ClassificationLevel.NORMAL, ClassificationLevel.fromCode(""));
        assertEquals(ClassificationLevel.NORMAL, ClassificationLevel.fromCode("weird"));
        assertEquals(ClassificationLevel.SENSITIVE, ClassificationLevel.fromCode(" SENSITIVE "));
    }

    @Test
    @DisplayName("canView：用户等级 >= 文档密级才可见")
    void canView() {
        assertTrue(ClassificationLevel.canView("normal", "normal"));
        assertFalse(ClassificationLevel.canView("normal", "sensitive"));
        assertFalse(ClassificationLevel.canView("sensitive", "restricted"));
        assertTrue(ClassificationLevel.canView("restricted", "restricted"));
        assertTrue(ClassificationLevel.canView("restricted", "normal"));
        // 文档无密级（null）视为 normal，normal 用户可见
        assertTrue(ClassificationLevel.canView("normal", null));
    }

    @Test
    @DisplayName("normal 用户剔除 sensitive/restricted 文档，保留 normal 与 FAQ")
    void normalUserFiltersHighLevelDocs() {
        Map<Long, String> levels = new HashMap<>();
        levels.put(1L, "normal");
        levels.put(2L, "sensitive");
        levels.put(3L, "restricted");
        List<SearchHitVO> hits = List.of(hit("1"), hit("2"), hit("3"), hit("faq-9"));

        List<SearchHitVO> kept = SearchItemClassificationFilter.filterByClearance(hits, levels, "normal");

        assertEquals(2, kept.size());
        assertEquals("1", kept.get(0).getItemId());
        assertEquals("faq-9", kept.get(1).getItemId()); // FAQ 不在文档级判定范围
    }

    @Test
    @DisplayName("sensitive 用户可看 sensitive，仍不可看 restricted")
    void sensitiveUser() {
        Map<Long, String> levels = Map.of(1L, "normal", 2L, "sensitive", 3L, "restricted");
        List<SearchHitVO> hits = List.of(hit("1"), hit("2"), hit("3"));

        List<SearchHitVO> kept = SearchItemClassificationFilter.filterByClearance(hits, levels, "sensitive");

        assertEquals(2, kept.size());
        assertEquals("1", kept.get(0).getItemId());
        assertEquals("2", kept.get(1).getItemId());
    }

    @Test
    @DisplayName("restricted 用户看全部")
    void restrictedUserSeesAll() {
        Map<Long, String> levels = Map.of(1L, "normal", 2L, "sensitive", 3L, "restricted");
        List<SearchHitVO> hits = List.of(hit("1"), hit("2"), hit("3"));
        assertEquals(3, SearchItemClassificationFilter.filterByClearance(hits, levels, "restricted").size());
    }

    @Test
    @DisplayName("文档密级缺省（map 无该 id）视为 normal，normal 用户可见")
    void missingDocLevelTreatedAsNormal() {
        List<SearchHitVO> hits = List.of(hit("1"), hit("2"));
        List<SearchHitVO> kept = SearchItemClassificationFilter.filterByClearance(hits, new HashMap<>(), "normal");
        assertEquals(2, kept.size());
    }
}
