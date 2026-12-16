package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.FavoriteEntity;
import com.airag.infrastructure.mapper.FavoriteMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

/** 用户收藏数据访问层（P2-14）。 */
@Repository
public class FavoriteRepository {

    private final FavoriteMapper mapper;

    public FavoriteRepository(FavoriteMapper mapper) {
        this.mapper = mapper;
    }

    public FavoriteEntity find(Long userId, Long itemId) {
        return mapper.selectOne(new LambdaQueryWrapper<FavoriteEntity>()
            .eq(FavoriteEntity::getUserId, userId)
            .eq(FavoriteEntity::getItemId, itemId)
            .last("limit 1"));
    }

    public boolean exists(Long userId, Long itemId) {
        return find(userId, itemId) != null;
    }

    public void add(FavoriteEntity entity) {
        if (entity.getCreatedAt() == null) entity.setCreatedAt(LocalDateTime.now());
        mapper.insert(entity);
    }

    public void remove(Long userId, Long itemId) {
        mapper.delete(new LambdaQueryWrapper<FavoriteEntity>()
            .eq(FavoriteEntity::getUserId, userId)
            .eq(FavoriteEntity::getItemId, itemId));
    }

    /** 分页查询用户收藏（可按 kbId 过滤）。 */
    public List<FavoriteEntity> listByUser(Long userId, Long kbId, int pageNo, int pageSize) {
        int offset = (pageNo - 1) * pageSize;
        LambdaQueryWrapper<FavoriteEntity> w = new LambdaQueryWrapper<FavoriteEntity>()
            .eq(FavoriteEntity::getUserId, userId)
            .orderByDesc(FavoriteEntity::getCreatedAt)
            .last("LIMIT " + offset + "," + pageSize);
        if (kbId != null) w.eq(FavoriteEntity::getKbId, kbId);
        return mapper.selectList(w);
    }

    public long countByUser(Long userId, Long kbId) {
        LambdaQueryWrapper<FavoriteEntity> w = new LambdaQueryWrapper<FavoriteEntity>()
            .eq(FavoriteEntity::getUserId, userId);
        if (kbId != null) w.eq(FavoriteEntity::getKbId, kbId);
        return mapper.selectCount(w);
    }
}
