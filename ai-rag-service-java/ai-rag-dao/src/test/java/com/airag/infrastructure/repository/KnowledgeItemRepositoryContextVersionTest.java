package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.ItemChunkEntity;
import com.airag.infrastructure.mapper.ChunkRevisionMapper;
import com.airag.infrastructure.mapper.FileAssetMapper;
import com.airag.infrastructure.mapper.ItemChunkMapper;
import com.airag.infrastructure.mapper.ItemVersionMapper;
import com.airag.infrastructure.mapper.KnowledgeItemMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.util.List;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 上下文窗口查询的版本收窄测试。
 *
 * <p>kb_item_chunk 多版本同表共存，靠 version_no / is_effective 区分。
 * 上下文展开若不限定版本，会把历史版本的同节/相邻分块拼进当前版本答案，
 * 导致答案与引用错版。</p>
 */
class KnowledgeItemRepositoryContextVersionTest {

    @BeforeAll
    static void initLambdaCache() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), ItemChunkEntity.class);
    }

    private final ItemChunkMapper itemChunkMapper = mock(ItemChunkMapper.class);
    private final KnowledgeItemRepository repository = new KnowledgeItemRepository(
            mock(KnowledgeItemMapper.class), mock(FileAssetMapper.class),
            mock(ItemVersionMapper.class), itemChunkMapper, mock(ChunkRevisionMapper.class));

    @SuppressWarnings({"unchecked", "rawtypes"})
    private LambdaQueryWrapper<ItemChunkEntity> captureSelectOne() {
        ArgumentCaptor<LambdaQueryWrapper> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(itemChunkMapper).selectOne(captor.capture());
        return captor.getValue();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private LambdaQueryWrapper<ItemChunkEntity> captureSelectList() {
        ArgumentCaptor<LambdaQueryWrapper> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(itemChunkMapper).selectList(captor.capture());
        return captor.getValue();
    }

    @Test
    void findChunkLocksToHitVersion() {
        when(itemChunkMapper.selectOne(any())).thenReturn(null);

        repository.findChunkByItemIdAndChunkNo(100L, 3, 7);

        LambdaQueryWrapper<ItemChunkEntity> wrapper = captureSelectOne();
        assertTrue(wrapper.getSqlSegment().contains("version_no = "), wrapper.getSqlSegment());
        assertFalse(wrapper.getSqlSegment().contains("is_effective"), wrapper.getSqlSegment());
        assertTrue(wrapper.getParamNameValuePairs().containsValue(7));
    }

    @Test
    void findChunkWithoutVersionFallsBackToEffectiveOnly() {
        when(itemChunkMapper.selectOne(any())).thenReturn(null);

        repository.findChunkByItemIdAndChunkNo(100L, 3);

        LambdaQueryWrapper<ItemChunkEntity> wrapper = captureSelectOne();
        assertTrue(wrapper.getSqlSegment().contains("is_effective = "), wrapper.getSqlSegment());
        assertFalse(wrapper.getSqlSegment().contains("version_no"), wrapper.getSqlSegment());
        assertTrue(wrapper.getParamNameValuePairs().containsValue(1));
    }

    @Test
    void sectionExpansionLocksToHitVersion() {
        when(itemChunkMapper.selectList(any())).thenReturn(List.of());

        repository.listChunksByItemIdAndSectionTitle(100L, "第一节", 7);

        LambdaQueryWrapper<ItemChunkEntity> wrapper = captureSelectList();
        assertTrue(wrapper.getSqlSegment().contains("version_no = "), wrapper.getSqlSegment());
        assertFalse(wrapper.getSqlSegment().contains("is_effective"), wrapper.getSqlSegment());
        assertTrue(wrapper.getParamNameValuePairs().containsValue(7));
    }

    @Test
    void sectionExpansionWithoutVersionFallsBackToEffectiveOnly() {
        when(itemChunkMapper.selectList(any())).thenReturn(List.of());

        repository.listChunksByItemIdAndSectionTitle(100L, "第一节");

        LambdaQueryWrapper<ItemChunkEntity> wrapper = captureSelectList();
        assertTrue(wrapper.getSqlSegment().contains("is_effective = "), wrapper.getSqlSegment());
        assertTrue(wrapper.getParamNameValuePairs().containsValue(1));
    }

    @Test
    void rangeExpansionLocksToHitVersion() {
        when(itemChunkMapper.selectList(any())).thenReturn(List.of());

        repository.listChunksByItemIdAndChunkNoRange(100L, 2, 4, 7);

        LambdaQueryWrapper<ItemChunkEntity> wrapper = captureSelectList();
        assertTrue(wrapper.getSqlSegment().contains("version_no = "), wrapper.getSqlSegment());
        assertFalse(wrapper.getSqlSegment().contains("is_effective"), wrapper.getSqlSegment());
        assertTrue(wrapper.getParamNameValuePairs().containsValue(7));
    }
}
