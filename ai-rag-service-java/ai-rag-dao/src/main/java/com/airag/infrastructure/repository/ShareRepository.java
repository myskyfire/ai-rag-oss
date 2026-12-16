package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.ShareEntity;
import com.airag.infrastructure.mapper.ShareMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

/** 分享外链数据访问层（P2-14）。 */
@Repository
public class ShareRepository {

    private final ShareMapper mapper;

    public ShareRepository(ShareMapper mapper) {
        this.mapper = mapper;
    }

    public void save(ShareEntity entity) {
        if (entity.getCreatedAt() == null) entity.setCreatedAt(LocalDateTime.now());
        if (entity.getRevoked() == null) entity.setRevoked(false);
        if (entity.getPermission() == null) entity.setPermission("read");
        mapper.insert(entity);
    }

    public ShareEntity findByToken(String token) {
        return mapper.selectOne(new LambdaQueryWrapper<ShareEntity>()
            .eq(ShareEntity::getShareToken, token)
            .last("limit 1"));
    }

    public void revoke(Long id, Long creatorId) {
        mapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ShareEntity>()
            .eq(ShareEntity::getId, id)
            .eq(ShareEntity::getCreatedBy, creatorId)
            .set(ShareEntity::getRevoked, true));
    }

    public List<ShareEntity> listByItem(Long itemId) {
        return mapper.selectList(new LambdaQueryWrapper<ShareEntity>()
            .eq(ShareEntity::getItemId, itemId)
            .orderByDesc(ShareEntity::getCreatedAt));
    }
}
