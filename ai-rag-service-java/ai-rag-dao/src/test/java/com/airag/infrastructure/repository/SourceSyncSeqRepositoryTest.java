package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.SourceSyncSeqEntity;
import com.airag.infrastructure.mapper.SourceSyncSeqMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Q2：单调同步序号 CAS 推进测试。
 */
class SourceSyncSeqRepositoryTest {

    @Test
    void 无记录时首次推进成功() {
        SourceSyncSeqMapper mapper = mock(SourceSyncSeqMapper.class);
        when(mapper.selectOne(any())).thenReturn(null);
        SourceSyncSeqRepository repo = new SourceSyncSeqRepository(mapper);
        assertTrue(repo.advance(1L, "ref-a", 10L));
        verify(mapper).insert(any(SourceSyncSeqEntity.class));
    }

    @Test
    void 序号不大于已接受最大值时拒收() {
        SourceSyncSeqMapper mapper = mock(SourceSyncSeqMapper.class);
        SourceSyncSeqEntity existing = new SourceSyncSeqEntity();
        existing.setLastSeq(10L);
        when(mapper.selectOne(any())).thenReturn(existing);
        SourceSyncSeqRepository repo = new SourceSyncSeqRepository(mapper);

        assertFalse(repo.advance(1L, "ref-a", 10L), "相等序号拒收");
        assertFalse(repo.advance(1L, "ref-a", 5L), "更小序号拒收");
        verify(mapper, never()).update(any(), any());
    }

    @Test
    void 序号大于已接受最大值时CAS更新成功() {
        SourceSyncSeqMapper mapper = mock(SourceSyncSeqMapper.class);
        SourceSyncSeqEntity existing = new SourceSyncSeqEntity();
        existing.setLastSeq(10L);
        when(mapper.selectOne(any())).thenReturn(existing);
        when(mapper.update(any(), any())).thenReturn(1);
        SourceSyncSeqRepository repo = new SourceSyncSeqRepository(mapper);
        assertTrue(repo.advance(1L, "ref-a", 11L));
        verify(mapper).update(any(), any());
    }
}
