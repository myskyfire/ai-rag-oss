package com.airag.domain.item.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.airag.domain.item.vo.KnowledgeItemDetailVO;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 验证 MCP/API 标签闭环第③步：ragGetItem/ragListFolderItems 读回 tags/metadata。
 *
 * <p>标签与元数据存于 kb_item.ext_attrs，转换器须把它们映射到 DetailVO，
 * 否则 agent 写入/检索标签后无法读回校验。</p>
 */
class KnowledgeItemConverterTagReadBackTest {

    @Test
    void readsTagsAndMetadataFromExtAttrs() {
        KnowledgeItemEntity entity = new KnowledgeItemEntity();
        entity.setId(1L);
        entity.setKbId(2L);
        entity.setTitle("升级手册");
        entity.setExtAttrs("{\"tags\":[\"升级\",\"运维\"],\"metadata\":{\"severity\":\"high\",\"owner\":\"ops\"}}");

        KnowledgeItemDetailVO vo = KnowledgeItemConverter.toDetail(entity, null);

        assertNotNull(vo.getTags());
        assertEquals(List.of("升级", "运维"), vo.getTags());
        assertNotNull(vo.getMetadata());
        assertEquals("high", vo.getMetadata().get("severity"));
        assertEquals("ops", vo.getMetadata().get("owner"));
    }

    @Test
    void readsCommaSeparatedTagsForLegacyData() {
        KnowledgeItemEntity entity = new KnowledgeItemEntity();
        entity.setExtAttrs("{\"tags\":\"升级, 运维, 安全\"}");
        KnowledgeItemDetailVO vo = KnowledgeItemConverter.toDetail(entity, null);
        assertEquals(List.of("升级", "运维", "安全"), vo.getTags());
    }

    @Test
    void nullWhenNoTagsOrMetadata() {
        KnowledgeItemEntity entity = new KnowledgeItemEntity();
        entity.setExtAttrs("{\"objectKey\":\"raw/x.md\"}");
        KnowledgeItemDetailVO vo = KnowledgeItemConverter.toDetail(entity, null);
        assertNull(vo.getTags());
        assertNull(vo.getMetadata());
    }

    @Test
    void tolerantOfMalformedExtAttrs() {
        KnowledgeItemEntity entity = new KnowledgeItemEntity();
        entity.setExtAttrs("not-json");
        KnowledgeItemDetailVO vo = KnowledgeItemConverter.toDetail(entity, null);
        assertTrue(vo.getTags() == null || vo.getTags().isEmpty());
    }

    @Test
    void readsClassificationLevelFromExtAttrs() {
        KnowledgeItemEntity entity = new KnowledgeItemEntity();
        entity.setExtAttrs("{\"classificationLevel\":\"restricted\",\"tags\":[\"内部\"]}");
        KnowledgeItemDetailVO vo = KnowledgeItemConverter.toDetail(entity, null);
        assertEquals("restricted", vo.getClassificationLevel());
    }

    @Test
    void nullClassificationLevelWhenAbsent() {
        KnowledgeItemEntity entity = new KnowledgeItemEntity();
        entity.setExtAttrs("{\"tags\":[\"内部\"]}");
        KnowledgeItemDetailVO vo = KnowledgeItemConverter.toDetail(entity, null);
        assertNull(vo.getClassificationLevel());
    }
}
