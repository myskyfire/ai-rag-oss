package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.SourceSyncSeqEntity;
import com.airag.infrastructure.mapper.SourceSyncSeqMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.time.LocalDateTime;
import org.springframework.stereotype.Repository;

/**
 * Q2：单调同步序号仓储。CAS 更新保证并发推送下序号单调递增，旧序号拒收。
 */
@Repository
public class SourceSyncSeqRepository {

    private final SourceSyncSeqMapper mapper;

    public SourceSyncSeqRepository(SourceSyncSeqMapper mapper) {
        this.mapper = mapper;
    }

    /** 查询已接受的最大序号；无记录返回 null。 */
    public Long findLastSeq(Long dataSourceId, String sourceRef) {
        SourceSyncSeqEntity e = mapper.selectOne(new QueryWrapper<SourceSyncSeqEntity>()
                .eq("data_source_id", dataSourceId)
                .eq("source_ref", sourceRef)
                .last("limit 1"));
        return e == null ? null : e.getLastSeq();
    }

    /**
     * 尝试把序号推进到 candidate。仅当 candidate 严格大于当前序号时成功。
     *
     * @return true=成功推进（可受理）；false=序号不增（旧序号/重复，拒收）
     */
    public boolean advance(Long dataSourceId, String sourceRef, long candidate) {
        Long current = findLastSeq(dataSourceId, sourceRef);
        if (current != null && candidate <= current) {
            return false;
        }
        if (current != null) {
            // CAS：并发下再次校验，防止两个请求同时通过上面的读取判断
            int rows = mapper.update(null, new UpdateWrapper<SourceSyncSeqEntity>()
                    .eq("data_source_id", dataSourceId)
                    .eq("source_ref", sourceRef)
                    .lt("last_seq", candidate)
                    .set("last_seq", candidate)
                    .set("updated_at", LocalDateTime.now()));
            return rows > 0;
        }
        SourceSyncSeqEntity entity = new SourceSyncSeqEntity();
        entity.setDataSourceId(dataSourceId);
        entity.setSourceRef(sourceRef);
        entity.setLastSeq(candidate);
        entity.setUpdatedAt(LocalDateTime.now());
        try {
            mapper.insert(entity);
            return true;
        } catch (Exception dup) {
            // 并发首次插入撞唯一键：回退到 CAS 更新
            int rows = mapper.update(null, new UpdateWrapper<SourceSyncSeqEntity>()
                    .eq("data_source_id", dataSourceId)
                    .eq("source_ref", sourceRef)
                    .lt("last_seq", candidate)
                    .set("last_seq", candidate)
                    .set("updated_at", LocalDateTime.now()));
            return rows > 0;
        }
    }
}
