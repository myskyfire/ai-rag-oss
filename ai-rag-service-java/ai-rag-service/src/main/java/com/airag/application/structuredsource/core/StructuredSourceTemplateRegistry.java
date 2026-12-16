package com.airag.application.structuredsource.core;

import com.airag.application.structuredsource.model.StructuredSourceTemplateKey;
import com.airag.application.structuredsource.spi.StructuredSourceTemplate;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Spring 自动发现的结构化来源模板注册表。
 *
 * <p>模板只能按 {@code templateId + templateVersion + inputFormat} 精确解析；重复键在启动时失败，
 * 禁止依赖 Bean 顺序或模糊 {@code supports} 匹配。</p>
 */
@Component
public class StructuredSourceTemplateRegistry {

    private final Map<StructuredSourceTemplateKey, StructuredSourceTemplate> templates;

    /**
     * 注册容器发现的所有模板，并拒绝精确键重复的启动配置。
     *
     * @param discoveredTemplates Spring 注入的模板实现列表
     */
    public StructuredSourceTemplateRegistry(List<StructuredSourceTemplate> discoveredTemplates) {
        Map<StructuredSourceTemplateKey, StructuredSourceTemplate> registered = new LinkedHashMap<>();
        for (StructuredSourceTemplate template : discoveredTemplates) {
            StructuredSourceTemplate existing = registered.putIfAbsent(template.key(), template);
            if (existing != null) {
                throw new IllegalStateException("Duplicate structured source template key " + template.key()
                        + ": " + existing.getClass().getName() + " and " + template.getClass().getName());
            }
        }
        this.templates = Map.copyOf(registered);
    }

    /**
     * 精确解析受支持模板。
     *
     * @param key 模板 ID、版本和输入格式组成的精确键
     * @return 已注册模板
     * @throws BizException 键未注册时抛出受控参数错误
     */
    public StructuredSourceTemplate resolve(StructuredSourceTemplateKey key) {
        StructuredSourceTemplate template = templates.get(key);
        if (template == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Unsupported structured source template");
        }
        return template;
    }
}
