package com.airag.infrastructure.repository;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper; import com.airag.infrastructure.entity.*; import com.airag.infrastructure.mapper.*; import org.springframework.stereotype.Repository;
@Repository public class PromptRepository { private final PromptTemplateMapper templates; private final PromptVersionMapper versions; private final PromptAssignmentMapper assignments; public PromptRepository(PromptTemplateMapper t,PromptVersionMapper v,PromptAssignmentMapper a){templates=t;versions=v;assignments=a;} public void saveTemplate(PromptTemplateEntity e){templates.insert(e);} public void saveVersion(PromptVersionEntity e){versions.insert(e);} public PromptTemplateEntity findTemplate(Long id){return templates.selectById(id);} public PromptVersionEntity findVersion(Long id){return versions.selectById(id);} public java.util.List<PromptVersionEntity> listVersions(Long id){return versions.selectList(new LambdaQueryWrapper<PromptVersionEntity>().eq(PromptVersionEntity::getTemplateId,id).orderByDesc(PromptVersionEntity::getVersionNo));} public int nextVersion(Long id){Integer v=versions.selectList(new LambdaQueryWrapper<PromptVersionEntity>().eq(PromptVersionEntity::getTemplateId,id).orderByDesc(PromptVersionEntity::getVersionNo).last("limit 1")).stream().findFirst().map(PromptVersionEntity::getVersionNo).orElse(0);return v+1;} public PromptAssignmentEntity assignment(Long kbId){return assignments.selectOne(new LambdaQueryWrapper<PromptAssignmentEntity>().eq(PromptAssignmentEntity::getKbId,kbId).eq(PromptAssignmentEntity::getPurpose,"ask_answer").last("limit 1"));} public void saveAssignment(PromptAssignmentEntity e){if(e.getId()==null) assignments.insert(e); else assignments.updateById(e);}
    /** 全部模板（平台 admin）。 */
    public java.util.List<PromptTemplateEntity> listAllTemplates(){return templates.selectList(new LambdaQueryWrapper<PromptTemplateEntity>().orderByDesc(PromptTemplateEntity::getCreatedAt));}
    /** 按知识库 ID 列表过滤模板（团队管理员，仅本团队 KB）。 */
    public java.util.List<PromptTemplateEntity> listTemplatesByKbIds(java.util.List<Long> kbIds){
        if(kbIds==null||kbIds.isEmpty())return new java.util.ArrayList<>();
        return templates.selectList(new LambdaQueryWrapper<PromptTemplateEntity>().in(PromptTemplateEntity::getKbId,kbIds).orderByDesc(PromptTemplateEntity::getCreatedAt));
    }
    /** 统计模板已有版本数。 */
    public long countVersions(Long templateId){Long n=versions.selectCount(new LambdaQueryWrapper<PromptVersionEntity>().eq(PromptVersionEntity::getTemplateId,templateId));return n==null?0L:n;}
    /** 某知识库当前激活的 prompt 版本 ID（用于列表回显激活状态）。 */
    public Long activeVersionId(Long kbId){PromptAssignmentEntity a=assignment(kbId);return a==null?null:a.getPromptVersionId();}
}
