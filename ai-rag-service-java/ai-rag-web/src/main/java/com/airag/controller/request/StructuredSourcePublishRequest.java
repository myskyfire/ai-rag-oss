package com.airag.controller.request;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.Map;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 已登记上游的结构化来源发布请求。
 *
 * <p>请求字段刻意收敛：调用方只提交来源、模板及业务 JSON；命名空间、身份、图参数和
 * 正文条目均由服务端派生。</p>
 */
@JsonIgnoreProperties(ignoreUnknown = false)
public class StructuredSourcePublishRequest {

    @NotBlank
    @Size(max = 64)
    private String sourceType;

    @NotBlank
    @Size(max = 512)
    private String sourceRef;

    @NotBlank
    @Size(max = 128)
    private String templateId;

    @NotBlank
    @Size(max = 64)
    private String templateVersion;

    @NotBlank
    @Size(max = 128)
    private String inputFormat;

    @NotNull
    private Map<String, Object> content;

    /**
     * 拒绝未知顶层字段，防止调用方静默扩展受控契约或伪造由服务端派生的身份、命名空间和图参数。
     *
     * @param name 未声明字段名
     * @param value 未声明字段值
     */
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported structured source field: " + name);
    }

    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }
    public String getTemplateId() { return templateId; }
    public void setTemplateId(String templateId) { this.templateId = templateId; }
    public String getTemplateVersion() { return templateVersion; }
    public void setTemplateVersion(String templateVersion) { this.templateVersion = templateVersion; }
    public String getInputFormat() { return inputFormat; }
    public void setInputFormat(String inputFormat) { this.inputFormat = inputFormat; }
    public Map<String, Object> getContent() { return content; }
    public void setContent(Map<String, Object> content) { this.content = content; }
}
