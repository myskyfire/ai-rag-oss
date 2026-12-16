package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 已登记结构化来源的发布授权记录。
 *
 * <p>取代原 {@code rag.structured-sources.registrations} 静态配置，将「哪个系统能往哪个知识库
 * 发布哪种来源」的授权关系落库，支持运行时增删改而不改配置、不重启。</p>
 */
@TableName("kb_structured_source_grant")
public class StructuredSourceGrantEntity {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;
    private String systemId;
    private String sourceType;
    private String kbCode;
    private String templateId;
    private String templateVersion;
    private String inputFormat;
    private String sourceNamespace;
    private String sourceRefPrefix;
    private Boolean enabled;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getSystemId() { return systemId; }
    public void setSystemId(String systemId) { this.systemId = systemId; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getKbCode() { return kbCode; }
    public void setKbCode(String kbCode) { this.kbCode = kbCode; }
    public String getTemplateId() { return templateId; }
    public void setTemplateId(String templateId) { this.templateId = templateId; }
    public String getTemplateVersion() { return templateVersion; }
    public void setTemplateVersion(String templateVersion) { this.templateVersion = templateVersion; }
    public String getInputFormat() { return inputFormat; }
    public void setInputFormat(String inputFormat) { this.inputFormat = inputFormat; }
    public String getSourceNamespace() { return sourceNamespace; }
    public void setSourceNamespace(String sourceNamespace) { this.sourceNamespace = sourceNamespace; }
    public String getSourceRefPrefix() { return sourceRefPrefix; }
    public void setSourceRefPrefix(String sourceRefPrefix) { this.sourceRefPrefix = sourceRefPrefix; }
    public Boolean getEnabled() { return enabled; }
    public void setEnabled(Boolean enabled) { this.enabled = enabled; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
