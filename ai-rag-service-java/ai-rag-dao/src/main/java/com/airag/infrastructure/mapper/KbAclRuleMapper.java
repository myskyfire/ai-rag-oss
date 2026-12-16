package com.airag.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.airag.infrastructure.entity.KbAclRuleEntity;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * ACL权限规则 Mapper。
 *
 * @author Copilot
 * @since 2026-07-02
 */
@Mapper
public interface KbAclRuleMapper extends BaseMapper<KbAclRuleEntity> {

    /**
     * 根据资源类型和资源ID查询所有ACL规则。
     *
     * @param resourceType 资源类型
     * @param resourceId   资源ID
     * @return ACL规则列表
     */
    List<KbAclRuleEntity> selectByResource(
        @Param("resourceType") String resourceType,
        @Param("resourceId") Long resourceId
    );

    /**
     * 检查用户是否对指定资源具有特定权限。
     *
     * @param resourceType   资源类型
     * @param resourceId     资源ID
     * @param subjectType    主体类型
     * @param subjectId      主体ID
     * @param permissionType 权限类型
     * @return 是否具有权限（true表示allow，false表示无权限或deny）
     */
    Boolean hasPermission(
        @Param("resourceType") String resourceType,
        @Param("resourceId") Long resourceId,
        @Param("subjectType") String subjectType,
        @Param("subjectId") Long subjectId,
        @Param("permissionType") String permissionType
    );
}
