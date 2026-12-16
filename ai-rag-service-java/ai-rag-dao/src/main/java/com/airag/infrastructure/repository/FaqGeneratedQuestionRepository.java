package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.FaqGeneratedQuestionEntity;
import com.airag.infrastructure.mapper.FaqGeneratedQuestionMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 自动生成候选问句数据访问层（Java 侧只读，写入由 Python worker 完成）。
 */
@Repository
public class FaqGeneratedQuestionRepository {

    private final FaqGeneratedQuestionMapper mapper;

    public FaqGeneratedQuestionRepository(FaqGeneratedQuestionMapper mapper) {
        this.mapper = mapper;
    }

    /** 按知识库列出问句，可按条目过滤，按创建时间倒序。 */
    public List<FaqGeneratedQuestionEntity> listByKb(Long kbId, Long itemId, int limit) {
        LambdaQueryWrapper<FaqGeneratedQuestionEntity> q = new LambdaQueryWrapper<>();
        q.eq(kbId != null, FaqGeneratedQuestionEntity::getKbId, kbId)
         .eq(itemId != null, FaqGeneratedQuestionEntity::getItemId, itemId)
         .orderByDesc(FaqGeneratedQuestionEntity::getCreatedAt)
         .last("LIMIT " + Math.max(1, Math.min(limit, 500)));
        return mapper.selectList(q);
    }

    /** 统计某条目已生成的问句数（供去重与效果评估）。 */
    public long countByItem(Long itemId) {
        LambdaQueryWrapper<FaqGeneratedQuestionEntity> q = new LambdaQueryWrapper<>();
        q.eq(FaqGeneratedQuestionEntity::getItemId, itemId);
        return mapper.selectCount(q);
    }
}
