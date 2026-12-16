package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.KbAclRuleEntity;
import java.util.Collection;
import java.util.List;

/**
 * ACL权限规则 Repository 接口。
 *
 * <p>代理 MyBatis Mapper，提供数据持久化操作。</p>
 *
 * @author Copilot
 * @since 2026-07-02
 */
public interface KbAclRuleRepository {

    /**
     * 查询资源的所有ACL规则。
     */
    List<KbAclRuleEntity> selectByResource(String resourceType, Long resourceId);

    /**
     * 创建或更新ACL规则。
     */
    int insert(KbAclRuleEntity entity);

    /**
     * 按 ID 查询单条规则。
     */
    KbAclRuleEntity selectById(Long id);

    /**
     * 删除ACL规则。
     */
    int deleteById(Long id);

    /**
     * 删除资源的所有ACL规则。
     */
    int deleteByResource(String resourceType, Long resourceId);

    /**
     * 查询用户对资源的所有有效权限。
     */
    List<String> selectPermissionsBySubject(
        String resourceType, Long resourceId,
        String subjectType, Long subjectId
    );

    /**
     * 批量查询一批资源的 ACL 规则（检索召回后 item 级过滤用）。
     *
     * <p>避免对每个命中逐条查库造成 N+1。空集合返回空列表，不进入数据库。</p>
     */
    List<KbAclRuleEntity> selectByResourceIds(String resourceType, Collection<Long> resourceIds);

    /**
     * 查询全部 ACL 规则（B10 定期复核导出用）。
     */
    List<KbAclRuleEntity> selectAll();
}
