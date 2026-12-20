package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 模型注册表实体。
 *
 * <p>设计依据：{@code RAG参数架构重构设计方案.md} §6</p>
 * <p>P2 预留 — 当前仅建表，完整 CRUD 功能后续激活。</p>
 */
@TableName("kb_model")
public class ModelEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 归属团队 ID：0=全局模型（历史兼容），>0=团队级 */
    private Long teamId;
    /** 归属用户 ID：0=团队级共享，>0=用户私有（优先级最高） */
    private Long userId;
    /** 模型来源：team=团队自带 Key（默认，存量兼容），trial=平台试用（平台登记 Key，团队按额度使用） */
    private String source;

    private String modelCode;
    private String modelName;
    private String modelType;
    private String provider;
    private String apiUrl;
    private String apiKeyRef;
    private Integer defaultDimension;
    private Integer maxTokens;
    private Integer isDefault;
    private Integer isEnabled;
    private String description;
    private String extConfig;
    private Integer sortOrder;
    private Long createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }

    public String getModelCode() { return modelCode; }
    public void setModelCode(String modelCode) { this.modelCode = modelCode; }

    public String getModelName() { return modelName; }
    public void setModelName(String modelName) { this.modelName = modelName; }

    public String getModelType() { return modelType; }
    public void setModelType(String modelType) { this.modelType = modelType; }

    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }

    public String getApiUrl() { return apiUrl; }
    public void setApiUrl(String apiUrl) { this.apiUrl = apiUrl; }

    public String getApiKeyRef() { return apiKeyRef; }
    public void setApiKeyRef(String apiKeyRef) { this.apiKeyRef = apiKeyRef; }

    public Integer getDefaultDimension() { return defaultDimension; }
    public void setDefaultDimension(Integer defaultDimension) { this.defaultDimension = defaultDimension; }

    public Integer getMaxTokens() { return maxTokens; }
    public void setMaxTokens(Integer maxTokens) { this.maxTokens = maxTokens; }

    public Integer getIsDefault() { return isDefault; }
    public void setIsDefault(Integer isDefault) { this.isDefault = isDefault; }

    public Integer getIsEnabled() { return isEnabled; }
    public void setIsEnabled(Integer isEnabled) { this.isEnabled = isEnabled; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getExtConfig() { return extConfig; }
    public void setExtConfig(String extConfig) { this.extConfig = extConfig; }

    public Integer getSortOrder() { return sortOrder; }
    public void setSortOrder(Integer sortOrder) { this.sortOrder = sortOrder; }

    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
