package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.KbAclRuleEntity;
import com.airag.infrastructure.mapper.KbAclRuleMapper;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.stereotype.Repository;

/**
 * ACL权限规则 Repository 实现。
 *
 * @author Copilot
 * @since 2026-07-02
 */
@Repository
public class KbAclRuleRepositoryImpl implements KbAclRuleRepository {

    private final KbAclRuleMapper kbAclRuleMapper;

    public KbAclRuleRepositoryImpl(KbAclRuleMapper kbAclRuleMapper) {
        this.kbAclRuleMapper = kbAclRuleMapper;
    }

    @Override
    public List<KbAclRuleEntity> selectByResource(String resourceType, Long resourceId) {
        LambdaQueryWrapper<KbAclRuleEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(KbAclRuleEntity::getResourceType, resourceType)
               .eq(KbAclRuleEntity::getResourceId, resourceId);
        return kbAclRuleMapper.selectList(wrapper);
    }

    @Override
    public int insert(KbAclRuleEntity entity) {
        return kbAclRuleMapper.insert(entity);
    }

    @Override
    public KbAclRuleEntity selectById(Long id) {
        return kbAclRuleMapper.selectById(id);
    }

    @Override
    public int deleteById(Long id) {
        return kbAclRuleMapper.deleteById(id);
    }

    @Override
    public int deleteByResource(String resourceType, Long resourceId) {
        LambdaQueryWrapper<KbAclRuleEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(KbAclRuleEntity::getResourceType, resourceType)
               .eq(KbAclRuleEntity::getResourceId, resourceId);
        return kbAclRuleMapper.delete(wrapper);
    }

    @Override
    public List<KbAclRuleEntity> selectByResourceIds(String resourceType, Collection<Long> resourceIds) {
        if (resourceIds == null || resourceIds.isEmpty()) {
            return Collections.emptyList();
        }
        LambdaQueryWrapper<KbAclRuleEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(KbAclRuleEntity::getResourceType, resourceType)
               .in(KbAclRuleEntity::getResourceId, resourceIds);
        return kbAclRuleMapper.selectList(wrapper);
    }

    @Override
    public List<KbAclRuleEntity> selectAll() {
        return kbAclRuleMapper.selectList(new LambdaQueryWrapper<KbAclRuleEntity>()
                .orderByAsc(KbAclRuleEntity::getResourceType, KbAclRuleEntity::getResourceId));
    }

    @Override
    public List<String> selectPermissionsBySubject(
        String resourceType, Long resourceId,
        String subjectType, Long subjectId
    ) {
        LambdaQueryWrapper<KbAclRuleEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(KbAclRuleEntity::getResourceType, resourceType)
               .eq(KbAclRuleEntity::getResourceId, resourceId)
               .eq(KbAclRuleEntity::getSubjectType, subjectType)
               .eq(KbAclRuleEntity::getSubjectId, subjectId)
               .eq(KbAclRuleEntity::getEffectType, "allow");

        List<KbAclRuleEntity> rules = kbAclRuleMapper.selectList(wrapper);
        return rules.stream()
                   .map(KbAclRuleEntity::getPermissionType)
                   .distinct()
                   .collect(Collectors.toList());
    }
}
