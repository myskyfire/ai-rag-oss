package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.infrastructure.entity.FaqEntity;
import com.airag.infrastructure.entity.ItemChunkEntity;
import com.airag.infrastructure.mapper.FaqMapper;
import com.airag.infrastructure.mapper.ItemChunkMapper;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * FAQ 数据访问层。只操作 Entity，不返回 VO/DTO。
 */
@Repository
public class FaqRepository {

    private final FaqMapper faqMapper;
    private final ItemChunkMapper itemChunkMapper;

    public FaqRepository(FaqMapper faqMapper, ItemChunkMapper itemChunkMapper) {
        this.faqMapper = faqMapper;
        this.itemChunkMapper = itemChunkMapper;
    }

    /**
     * 保存 FAQ，返回持久化后的 Entity。
     */
    public FaqEntity save(FaqEntity entity) {
        faqMapper.insert(entity);
        return entity;
    }

    /**
     * 按 ID 查询。
     */
    public FaqEntity findById(Long faqId) {
        FaqEntity entity = faqMapper.selectById(faqId);
        if (entity == null || Integer.valueOf(1).equals(entity.getIsDeleted())) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "FAQ not found: " + faqId);
        }
        return entity;
    }

    /**
     * 覆盖更新 FAQ 字段。
     */
    public FaqEntity update(FaqEntity entity) {
        faqMapper.updateById(entity);
        return entity;
    }

    /**
     * 逻辑删除。
     */
    public void softDelete(Long faqId) {
        FaqEntity entity = faqMapper.selectById(faqId);
        if (entity == null || Integer.valueOf(1).equals(entity.getIsDeleted())) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "FAQ not found: " + faqId);
        }
        entity.setIsDeleted(1);
        entity.setStatus("deleted");
        faqMapper.updateById(entity);
    }

    /**
     * 按知识库 ID + productLine + faqCategory 查询列表。
     */
    public List<FaqEntity> listByKbId(Long kbId, String productLine, String faqCategory) {
        LambdaQueryWrapper<FaqEntity> wrapper = new LambdaQueryWrapper<FaqEntity>()
                .eq(FaqEntity::getIsDeleted, 0)
                .orderByAsc(FaqEntity::getId);
        if (kbId != null) {
            wrapper.eq(FaqEntity::getKbId, kbId);
        }
        if (productLine != null && !productLine.isBlank()) {
            wrapper.eq(FaqEntity::getProductLine, productLine);
        }
        if (faqCategory != null && !faqCategory.isBlank()) {
            wrapper.eq(FaqEntity::getFaqCategory, faqCategory);
        }
        return faqMapper.selectList(wrapper);
    }

    /**
     * 查询可参与检索的 FAQ：未删除 + active + 已发布 + 有效期内。
     *
     * <p>审批态词表已统一：新值 published（已发布），兼容存量旧值 approved（同义）。
     * 供 FAQ 优先匹配使用；约定：空 kbIds 表示不过滤。</p>
     */
    public List<FaqEntity> listRetrievable(java.util.Collection<Long> kbIds) {
        LambdaQueryWrapper<FaqEntity> wrapper = new LambdaQueryWrapper<FaqEntity>()
                .eq(FaqEntity::getIsDeleted, 0)
                .eq(FaqEntity::getStatus, "active")
                .in(FaqEntity::getReviewStatus, "published", "approved");
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        // 注意：必须用 or()，否则生成 (IS NULL AND <= now) 恒为 false，把 NULL（无时效限制）的条目全过滤掉
        wrapper.and(w -> w.isNull(FaqEntity::getEffectiveFrom).or().le(FaqEntity::getEffectiveFrom, now));
        wrapper.and(w -> w.isNull(FaqEntity::getEffectiveTo).or().ge(FaqEntity::getEffectiveTo, now));
        if (kbIds != null && !kbIds.isEmpty()) {
            wrapper.in(FaqEntity::getKbId, kbIds);
        }
        return faqMapper.selectList(wrapper);
    }

    /**
     * 按知识库 ID 统计未删除的 FAQ 数量。
     */
    public int countByKbId(Long kbId) {
        Long count = faqMapper.selectCount(
                new LambdaQueryWrapper<FaqEntity>()
                        .eq(FaqEntity::getKbId, kbId)
                        .eq(FaqEntity::getIsDeleted, Integer.valueOf(0)));
        return count != null ? count.intValue() : 0;
    }

    /**
     * CAS 更新 FAQ 审批态，返回影响行数（0 表示并发下状态已变）。
     * 审批人/意见由调用方写入 kb_review_audit，不污染 FAQ 业务字段。
     */
    public int updateReviewStatus(Long faqId, String fromStatus, String toStatus) {
        LambdaUpdateWrapper<FaqEntity> wrapper = new LambdaUpdateWrapper<FaqEntity>()
                .eq(FaqEntity::getId, faqId)
                .eq(FaqEntity::getReviewStatus, fromStatus)
                .eq(FaqEntity::getIsDeleted, 0)
                .set(FaqEntity::getReviewStatus, toStatus);
        return faqMapper.update(null, wrapper);
    }

    /**
     * 分页查询待审 FAQ（review_status=in_review，未删除）。
     */
    public com.baomidou.mybatisplus.core.metadata.IPage<FaqEntity> selectPendingReviewPage(
            Long teamId, Long kbId, String keyword, int pageNo, int pageSize) {
        LambdaQueryWrapper<FaqEntity> wrapper = new LambdaQueryWrapper<FaqEntity>()
                .eq(FaqEntity::getIsDeleted, 0)
                .eq(FaqEntity::getReviewStatus, "in_review");
        if (teamId != null) {
            wrapper.eq(FaqEntity::getTeamId, teamId);
        }
        if (kbId != null) {
            wrapper.eq(FaqEntity::getKbId, kbId);
        }
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(FaqEntity::getQuestion, keyword);
        }
        wrapper.orderByDesc(FaqEntity::getId);
        return faqMapper.selectPage(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(pageNo, pageSize), wrapper);
    }

    /**
     * 按 itemId 查询切片。
     */
    public List<ItemChunkEntity> listChunksByItemId(Long itemId) {
        LambdaQueryWrapper<ItemChunkEntity> wrapper = new LambdaQueryWrapper<ItemChunkEntity>()
                .eq(ItemChunkEntity::getItemId, itemId)
                .ne(ItemChunkEntity::getChunkText, "")
                .orderByAsc(ItemChunkEntity::getChunkNo);
        return itemChunkMapper.selectList(wrapper);
    }
}
