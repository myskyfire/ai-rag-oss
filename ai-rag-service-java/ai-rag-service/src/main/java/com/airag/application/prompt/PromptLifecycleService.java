package com.airag.application.prompt;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.infrastructure.entity.PromptAssignmentEntity;
import com.airag.infrastructure.entity.PromptTemplateEntity;
import com.airag.infrastructure.entity.PromptVersionEntity;
import com.airag.infrastructure.repository.PromptRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 受控 Prompt 生命周期；模板变量只能由服务端输入。 */
@Component
public class PromptLifecycleService {
    private static final Set<String> ALLOWED = Set.of("query","contexts","graph_context","citation_instructions","locale");
    private final PromptRepository repository;
    public PromptLifecycleService(PromptRepository repository){this.repository=repository;}
    public PromptTemplateEntity createTemplate(String key, Long kbId, Long userId){ if(key==null||!key.matches("[a-z0-9_]{3,64}"))throw new BizException(ErrorCodes.BAD_REQUEST,"promptKey 格式无效"); PromptTemplateEntity t=new PromptTemplateEntity();t.setPromptKey(key);t.setPurpose("ask_answer");t.setKbId(kbId);t.setStatus("draft");t.setCreatedBy(userId);t.setCreatedAt(LocalDateTime.now());t.setUpdatedAt(LocalDateTime.now());repository.saveTemplate(t);return t; }
    public PromptVersionEntity addVersion(Long templateId,String content,String reason,Long userId){ validate(content); PromptVersionEntity v=new PromptVersionEntity();v.setTemplateId(templateId);v.setVersionNo(repository.nextVersion(templateId));v.setContent(content);v.setVariableSchemaJson("[\"query\",\"contexts\",\"graph_context\",\"citation_instructions\",\"locale\"]");v.setContentHash(hash(content));v.setValidationStatus("valid");v.setChangeReason(reason);v.setCreatedBy(userId);v.setCreatedAt(LocalDateTime.now());repository.saveVersion(v);return v; }
    public void activate(Long kbId,Long versionId,Long userId){ PromptVersionEntity v=repository.findVersion(versionId);if(v==null||!"valid".equals(v.getValidationStatus()))throw new BizException(ErrorCodes.UNPROCESSABLE,"Prompt 版本不存在或未通过校验"); PromptAssignmentEntity a=repository.assignment(kbId);if(a==null){a=new PromptAssignmentEntity();a.setKbId(kbId);a.setPurpose("ask_answer");a.setVersionLock(0);} else a.setPriorVersionId(a.getPromptVersionId());a.setPromptVersionId(versionId);a.setRolloutState("active");a.setActivatedBy(userId);a.setActivatedAt(LocalDateTime.now());repository.saveAssignment(a); }
    public String resolve(Long kbId,Map<String,String> values,String fallback){ PromptAssignmentEntity a=repository.assignment(kbId);if(a==null)return fallback;PromptVersionEntity v=repository.findVersion(a.getPromptVersionId());if(v==null||!"valid".equals(v.getValidationStatus()))return fallback;String output=v.getContent();for(String k:ALLOWED)output=output.replace("{{"+k+"}}",values.getOrDefault(k,""));return output; }
    public List<PromptVersionEntity> versions(Long templateId){return repository.listVersions(templateId);} public PromptTemplateEntity template(Long id){return repository.findTemplate(id);}

    /**
     * 模板列表（管理页）。kbIds == null 表示平台 admin 看全部，否则仅这些知识库的模板。
     * 每条附带版本数与所属 KB 当前激活版本，便于列表直接渲染。
     */
    public List<Map<String, Object>> listTemplates(java.util.List<Long> kbIds) {
        List<PromptTemplateEntity> templates = kbIds == null
                ? repository.listAllTemplates() : repository.listTemplatesByKbIds(kbIds);
        List<Map<String, Object>> out = new java.util.ArrayList<>();
        for (PromptTemplateEntity t : templates) {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("id", t.getId());
            m.put("promptKey", t.getPromptKey());
            m.put("purpose", t.getPurpose());
            m.put("status", t.getStatus());
            m.put("kbId", t.getKbId());
            m.put("versionCount", repository.countVersions(t.getId()));
            Long active = repository.activeVersionId(t.getKbId());
            m.put("active", active != null && repository.listVersions(t.getId()).stream()
                    .anyMatch(v -> v.getId().equals(active)));
            m.put("activeVersionId", active);
            m.put("createdBy", t.getCreatedBy());
            m.put("createdAt", t.getCreatedAt());
            out.add(m);
        }
        return out;
    }
    private void validate(String content){if(content==null||content.isBlank()||content.length()>20000)throw new BizException(ErrorCodes.BAD_REQUEST,"Prompt 内容为空或超长");java.util.regex.Matcher m=java.util.regex.Pattern.compile("\\{\\{([^}]+)}}").matcher(content);while(m.find())if(!ALLOWED.contains(m.group(1).trim()))throw new BizException(ErrorCodes.BAD_REQUEST,"Prompt 包含未允许变量: "+m.group(1)); if(content.toLowerCase().contains("authorization")||content.toLowerCase().contains("api_key"))throw new BizException(ErrorCodes.BAD_REQUEST,"Prompt 不允许包含凭据类字段");}
    private static String hash(String s){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
}
