package com.airag.domain.model.vo;

import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * 模型 VO，供 API 响应使用。
 *
 * <p>密钥安全：apiKeyRef 存储密文，仅供内部运行时解析，通过 {@code @JsonIgnore}
 * 保证不出现在任何 API 响应中；前端仅可见 {@code apiKeyMasked}（脱敏串）与
 * {@code apiKeyConfigured}（是否已配置）。</p>
 */
public class ModelVO {

    private Long id;
    /** 归属团队 ID：0=全局 */
    private Long teamId;
    /** 归属用户 ID：0=团队级共享 */
    private Long userId;
    /** 模型来源：team=团队自带Key，trial=平台试用 */
    private String source;
    private String modelCode;
    private String modelName;
    private String modelType;
    private String provider;
    private String apiUrl;
    /** 密文，仅供内部运行时解析；不序列化到前端 */
    @JsonIgnore
    private String apiKeyRef;
    /** 脱敏串（如 sk-a1b2****wxyz），供前端展示"已配置"状态 */
    private String apiKeyMasked;
    /** 是否已配置密钥 */
    private Boolean apiKeyConfigured;
    private Integer defaultDimension;
    private Integer maxTokens;
    private Integer isDefault;
    private Integer isEnabled;
    private String description;
    private String extConfig;
    private Integer sortOrder;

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

    public String getApiKeyMasked() { return apiKeyMasked; }
    public void setApiKeyMasked(String apiKeyMasked) { this.apiKeyMasked = apiKeyMasked; }

    public Boolean getApiKeyConfigured() { return apiKeyConfigured; }
    public void setApiKeyConfigured(Boolean apiKeyConfigured) { this.apiKeyConfigured = apiKeyConfigured; }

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
}
