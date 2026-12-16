package com.airag.application.structuredsource.core;

import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import com.airag.application.structuredsource.api.StructuredSourcePublishCommand;
import com.airag.common.trace.TraceIdHolder;
import com.airag.infrastructure.repository.StructuredSourcePublicationRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 以规范化有效请求摘要保护结构化发布的一次逻辑所有权。
 */
@Component
public class StructuredSourcePublicationIdempotencyService {

    private final StructuredSourcePublicationRepository repository;
    private final ObjectMapper objectMapper = JsonMapper.builder()
            .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true).build();

    public StructuredSourcePublicationIdempotencyService(StructuredSourcePublicationRepository repository) {
        this.repository = repository;
    }

    /**
     * 基于调用方、知识库、来源范围和幂等键认领一次逻辑发布。
     *
     * <p>该摘要用于识别“同一幂等键绑定了不同有效请求”，并非用于跨幂等键的内容去重；
     * 真正的跨实例互斥由仓储层数据库唯一约束完成。</p>
     *
     * @param command 已由控制层补全调用方身份的发布命令
     * @param sourceNamespace 经来源登记和模板匹配确认的命名空间
     * @return 新建、重放、冲突或处理中认领结果
     */
    public StructuredSourcePublicationRepository.ClaimResult claim(StructuredSourcePublishCommand command,
                                                                     String sourceNamespace) {
        String digest = digest(command);
        return repository.claim(new StructuredSourcePublicationRepository.ClaimRequest(
                command.getSourceSystemId(), command.getKbId(), sourceNamespace, command.getSourceRef(),
                command.getIdempotencyKey(), digest, command.getSourceType(), command.getTemplateId(),
                command.getTemplateVersion(), command.getInputFormat(), TraceIdHolder.getOrCreate()));
    }

    /**
     * 计算规范化有效请求的 SHA-256 摘要。
     *
     * <p>摘要覆盖调用方、KB、来源、精确模板版本、输入格式和正文；不覆盖幂等键、trace 或 Header
     * 的表示差异，保证同一有效请求在重试时得到稳定比较结果。</p>
     *
     * @param command 已完成字段校验的发布命令
     * @return 小写十六进制 SHA-256 摘要
     */
    public String digest(StructuredSourcePublishCommand command) {
        Map<String, Object> effective = new LinkedHashMap<>();
        effective.put("callerSystemId", command.getSourceSystemId());
        effective.put("kbId", command.getKbId());
        effective.put("sourceType", command.getSourceType());
        effective.put("sourceRef", command.getSourceRef());
        effective.put("templateId", command.getTemplateId());
        effective.put("templateVersion", command.getTemplateVersion());
        effective.put("inputFormat", command.getInputFormat());
        effective.put("content", command.getContent());
        try {
            byte[] bytes = objectMapper.writeValueAsString(effective).getBytes(StandardCharsets.UTF_8);
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder result = new StringBuilder();
            for (byte item : hash) result.append(String.format("%02x", item));
            return result.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Unable to hash structured source publish request", e);
        }
    }
}
