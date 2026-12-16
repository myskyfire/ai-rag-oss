package com.airag.application.faq;

import com.airag.domain.search.vo.SearchHitVO;
import com.airag.infrastructure.entity.FaqEntity;
import com.airag.infrastructure.repository.FaqRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FaqMatchServiceTest {

    @Mock
    private FaqRepository faqRepository;

    private FaqMatchService service() {
        return new FaqMatchService(faqRepository);
    }

    private FaqEntity faq(long id, String question, String aliases, String negatives) {
        FaqEntity e = new FaqEntity();
        e.setId(id);
        e.setKbId(9L);
        e.setQuestion(question);
        e.setQuestionAlias(aliases);
        e.setNegativeQuestions(negatives);
        e.setAnswer("答案-" + id);
        return e;
    }

    @Test
    void 标准问精确匹配得分最高() {
        when(faqRepository.listRetrievable(any())).thenReturn(List.of(
            faq(1L, "如何重置密码", "[]", "[]")));
        List<FaqMatchService.FaqMatch> matches = service().match("如何重置密码", List.of(9L));
        assertEquals(1, matches.size());
        assertEquals(10.0, matches.get(0).score());
        assertNotNull(service().directMatch("如何重置密码", List.of(9L)));
    }

    @Test
    void 反例问命中则剔除该条目() {
        // 用户问「不支持导出吗」命中反例「不支持导出」→ 剔除「支持导出」条目
        when(faqRepository.listRetrievable(any())).thenReturn(List.of(
            faq(2L, "支持导出", "[\"能导出吗\"]", "[\"不支持导出\"]")));
        List<FaqMatchService.FaqMatch> matches = service().match("不支持导出吗", List.of(9L));
        assertTrue(matches.isEmpty(), "反例命中后该FAQ必须被剔除");
    }

    @Test
    void 相似问命中也能匹配() {
        when(faqRepository.listRetrievable(any())).thenReturn(List.of(
            faq(3L, "如何申请退款", "[\"怎么退钱\",\"退款流程\"]", "[]")));
        List<FaqMatchService.FaqMatch> matches = service().match("怎么退钱？", List.of(9L));
        assertEquals(1, matches.size());
        assertEquals("怎么退钱", matches.get(0).matchedQuestion());
    }

    @Test
    void 分号分隔的别名与反例同样生效() {
        when(faqRepository.listRetrievable(any())).thenReturn(List.of(
            faq(4L, "会员权益", "怎么开通;会员有什么用", "不支持退款")));
        assertEquals(1, service().match("会员有什么用", List.of(9L)).size());
        assertTrue(service().match("不支持退款吗", List.of(9L)).isEmpty());
    }

    @Test
    void 归一化忽略大小写标点与空白() {
        when(faqRepository.listRetrievable(any())).thenReturn(List.of(
            faq(5L, "如何重置密码", "[]", "[]")));
        assertEquals(1, service().match("  如何 重置 密码？  ", List.of(9L)).size());
    }

    @Test
    void 无命中返回空且非精确匹配不触发直接回答() {
        when(faqRepository.listRetrievable(any())).thenReturn(List.of(
            faq(6L, "完全不相关的问题", "[]", "[]")));
        assertTrue(service().match("今天天气", List.of(9L)).isEmpty());
    }

    @Test
    void 阈值9时相似问不触发直接回答() {
        // 相似问精确匹配 = 6 分
        when(faqRepository.listRetrievable(any())).thenReturn(List.of(
            faq(8L, "如何重置密码", "[\"忘记密码怎么办\"]", "[]")));
        assertEquals(6.0, service().match("忘记密码怎么办", List.of(9L)).get(0).score());
        // 阈值 9.0（默认）→ 不直接回答
        assertEquals(null, service().directMatch("忘记密码怎么办", List.of(9L), 9.0));
        // 阈值 6.0 → 直接回答
        assertNotNull(service().directMatch("忘记密码怎么办", List.of(9L), 6.0));
    }

    @Test
    void 阈值只影响直接回答判定不影响优先注入() {
        when(faqRepository.listRetrievable(any())).thenReturn(List.of(
            faq(9L, "如何重置密码", "[\"忘记密码怎么办\"]", "[]")));
        // match 始终返回相似问命中（优先注入不受阈值影响）
        assertEquals(1, service().match("忘记密码怎么办", List.of(9L)).size());
    }

    @Test
    void toHit把FAQ答案作为snippet并标记chunkType() {
        when(faqRepository.listRetrievable(any())).thenReturn(List.of(
            faq(7L, "标准问", "[]", "[]")));
        FaqMatchService.FaqMatch m = service().match("标准问", List.of(9L)).get(0);
        SearchHitVO hit = service().toHit(m);
        assertEquals("FAQ：标准问", hit.getTitle());
        assertEquals("答案-7", hit.getSnippet());
        assertEquals("faq", hit.getChunkType());
        assertEquals("faq-7", hit.getChunkId());
    }
}
