package com.airag.application.structuredsource.core;

import com.airag.application.structuredsource.api.StructuredSourcePublishCommand;
import com.airag.application.structuredsource.model.StructuredSourceEntityProjection;
import com.airag.application.structuredsource.model.StructuredSourceIngestionProfile;
import com.airag.application.structuredsource.model.StructuredSourcePublishContext;
import com.airag.domain.item.dto.CreateKnowledgeItemCommand;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 将通用投影转换为受控知识条目创建命令。
 *
 * <p>统一强制 {@code api_push} 来源类型，并从服务端 scope 派生实体 sourceRef；模板只能提供
 * 已验证的正文和白名单元数据。本组件不持久化条目，也不派发异步任务。</p>
 */
@Component
public class StructuredSourceItemAssembler {

    /**
     * 组装一个由发布核心负责持久化的文本知识条目命令。
     *
     * @param command 已认证调用方对应的发布命令
     * @param context 服务端派生的发布范围
     * @param entity 模板投影的单个通用实体
     * @param profile 经模板批准的摄取配置
     * @return 不含副作用的知识条目创建命令
     */
    public CreateKnowledgeItemCommand assemble(StructuredSourcePublishCommand command,
                                               StructuredSourcePublishContext context,
                                               StructuredSourceEntityProjection entity,
                                               StructuredSourceIngestionProfile profile) {
        CreateKnowledgeItemCommand item = new CreateKnowledgeItemCommand();
        item.setKbId(command.getKbId());
        item.setItemTitle(entity.name());
        item.setKnowledgeType("document");
        item.setSourceType("api_push");
        item.setSourceRef(context.scope().entitySourceRef(entity.externalId()));
        item.setContent(entity.markdown());
        item.setDescription("Structured source " + entity.externalType() + ": " + entity.name());
        item.setTags(tags(context, entity, profile));
        item.setMetadata(metadata(command, context, entity, profile));
        item.setExtAttrs(extAttrs(entity));
        item.setPresetTemplate(profile.presetTemplate());
        return item;
    }

    private List<String> tags(StructuredSourcePublishContext context,
                              StructuredSourceEntityProjection entity,
                              StructuredSourceIngestionProfile profile) {
        List<String> result = new ArrayList<>();
        result.add("structured-source");
        result.add(context.scope().sourceNamespace());
        result.add(entity.externalType());
        if (profile.semanticTags() != null) {
            result.addAll(profile.semanticTags());
        }
        return result.stream().filter(value -> value != null && !value.isBlank()).distinct().toList();
    }

    private Map<String, Object> metadata(StructuredSourcePublishCommand command,
                                         StructuredSourcePublishContext context,
                                         StructuredSourceEntityProjection entity,
                                         StructuredSourceIngestionProfile profile) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (profile.itemMetadata() != null) {
            result.putAll(profile.itemMetadata());
        }
        if (entity.metadata() != null) {
            result.putAll(entity.metadata());
        }
        result.put("sourceSystemId", command.getSourceSystemId());
        result.put("upstreamSourceRef", command.getSourceRef());
        result.put("templateId", command.getTemplateId());
        result.put("templateVersion", command.getTemplateVersion());
        result.put("sourceNamespace", context.scope().sourceNamespace());
        result.put("externalId", entity.externalId());
        result.put("externalType", entity.externalType());
        result.put("contentHash", entity.contentHash());
        return result;
    }

    private Map<String, Object> extAttrs(StructuredSourceEntityProjection entity) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("structuredSource", true);
        result.put("structuredEntityId", entity.externalId());
        result.put("structuredEntityType", entity.externalType());
        result.put("structuredContentHash", entity.contentHash());
        return result;
    }
}
