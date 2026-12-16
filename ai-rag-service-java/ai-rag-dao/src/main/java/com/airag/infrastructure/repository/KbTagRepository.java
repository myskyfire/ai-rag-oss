package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.KbTagEntity;
import com.airag.infrastructure.mapper.KbTagMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 知识库标签字典数据访问层。 */
@Repository
public class KbTagRepository {

    private final KbTagMapper mapper;

    public KbTagRepository(KbTagMapper mapper) {
        this.mapper = mapper;
    }

    public List<KbTagEntity> listByKb(Long kbId) {
        return mapper.selectList(new LambdaQueryWrapper<KbTagEntity>()
                .eq(KbTagEntity::getKbId, kbId)
                .orderByAsc(KbTagEntity::getSortOrder)
                .orderByAsc(KbTagEntity::getId));
    }

    public KbTagEntity findByName(Long kbId, String name) {
        return mapper.selectOne(new LambdaQueryWrapper<KbTagEntity>()
                .eq(KbTagEntity::getKbId, kbId)
                .eq(KbTagEntity::getName, name)
                .last("limit 1"));
    }

    public KbTagEntity findById(Long id) {
        return mapper.selectById(id);
    }

    public KbTagEntity save(KbTagEntity entity) {
        mapper.insert(entity);
        return entity;
    }

    public boolean update(KbTagEntity entity) {
        return mapper.updateById(entity) > 0;
    }

    /** 删除时校验属于指定 KB，避免跨库误删。 */
    public boolean delete(Long id, Long kbId) {
        return mapper.delete(new LambdaQueryWrapper<KbTagEntity>()
                .eq(KbTagEntity::getId, id)
                .eq(KbTagEntity::getKbId, kbId)) > 0;
    }

    public List<KbTagEntity> findByNames(Long kbId, List<String> names) {
        if (names == null || names.isEmpty()) {
            return List.of();
        }
        return mapper.selectList(new LambdaQueryWrapper<KbTagEntity>()
                .eq(KbTagEntity::getKbId, kbId)
                .in(KbTagEntity::getName, names));
    }
}
