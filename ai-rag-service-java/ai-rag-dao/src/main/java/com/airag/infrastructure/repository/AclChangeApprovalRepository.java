package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.AclChangeApprovalEntity;
import com.airag.infrastructure.mapper.AclChangeApprovalMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * B6：授权变更审批台账仓储。
 */
@Repository
public class AclChangeApprovalRepository {

    private final AclChangeApprovalMapper mapper;

    public AclChangeApprovalRepository(AclChangeApprovalMapper mapper) {
        this.mapper = mapper;
    }

    public void insert(AclChangeApprovalEntity entity) {
        mapper.insert(entity);
    }

    public AclChangeApprovalEntity findById(Long id) {
        return mapper.selectById(id);
    }

    public List<AclChangeApprovalEntity> listByStatus(String status) {
        return mapper.selectList(new LambdaQueryWrapper<AclChangeApprovalEntity>()
                .eq(AclChangeApprovalEntity::getStatus, status)
                .orderByDesc(AclChangeApprovalEntity::getCreatedAt));
    }

    public void update(AclChangeApprovalEntity entity) {
        mapper.updateById(entity);
    }
}
