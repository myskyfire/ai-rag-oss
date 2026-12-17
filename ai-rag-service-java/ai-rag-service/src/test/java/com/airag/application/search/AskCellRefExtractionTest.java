package com.airag.application.search;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 单元格级 citation 标记提取测试。 */
class AskCellRefExtractionTest {

    @Test
    void extractsCellRefFromTableSnippet() {
        String snippet = "[ref:系统清单!B3] [subtotal] 任务=小计 | 负责人=王英杰";
        assertEquals("系统清单!B3", AskUseCase.extractCellRef(snippet));
    }

    @Test
    void returnsNullForNonTableSnippet() {
        assertNull(AskUseCase.extractCellRef("普通文本片段"));
        assertNull(AskUseCase.extractCellRef(null));
    }
}
