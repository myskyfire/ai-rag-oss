package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.StructuredSourceGrantEntity;
import com.airag.infrastructure.mapper.StructuredSourceGrantMapper;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 结构化来源发布授权的数据访问层。
 *
 * <p>授权按调用系统、来源类型、知识库编码与精确模板三元组查询；未命中或未启用即拒绝。</p>
 */
@Repository
public class StructuredSourceGrantRepository {

    private final StructuredSourceGrantMapper mapper;

    public StructuredSourceGrantRepository(StructuredSourceGrantMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * 查找唯一启用的授权记录；未命中返回 {@code null}。
     *
     * @param systemId 已认证上游系统标识
     * @param sourceType 来源类型
     * @param kbCode 知识库编码
     * @param templateId 模板标识
     * @param templateVersion 模板精确版本
     * @param inputFormat 输入格式
     * @return 匹配且启用的授权记录，否则 {@code null}
     */
    public StructuredSourceGrantEntity findEnabled(String systemId, String sourceType, String kbCode,
                                                   String templateId, String templateVersion, String inputFormat) {
        return mapper.selectOne(new LambdaQueryWrapper<StructuredSourceGrantEntity>()
                .eq(StructuredSourceGrantEntity::getSystemId, systemId)
                .eq(StructuredSourceGrantEntity::getSourceType, sourceType)
                .eq(StructuredSourceGrantEntity::getKbCode, kbCode)
                .eq(StructuredSourceGrantEntity::getTemplateId, templateId)
                .eq(StructuredSourceGrantEntity::getTemplateVersion, templateVersion)
                .eq(StructuredSourceGrantEntity::getInputFormat, inputFormat)
                .eq(StructuredSourceGrantEntity::getEnabled, true)
                .last("limit 1"));
    }

    public List<StructuredSourceGrantEntity> listAll() {
        return mapper.selectList(new LambdaQueryWrapper<StructuredSourceGrantEntity>()
                .orderByAsc(StructuredSourceGrantEntity::getKbCode)
                .orderByAsc(StructuredSourceGrantEntity::getSystemId));
    }

    public StructuredSourceGrantEntity findById(Long id) {
        return mapper.selectById(id);
    }

    public void insert(StructuredSourceGrantEntity entity) {
        mapper.insert(entity);
    }

    public void update(StructuredSourceGrantEntity entity) {
        mapper.updateById(entity);
    }

    public void delete(Long id) {
        mapper.deleteById(id);
    }
}
