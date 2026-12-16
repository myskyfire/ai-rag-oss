package com.airag.domain.model.dto;

/**
 * 更新模型命令。
 *
 * <p>P2 预留。</p>
 */
public class UpdateModelCommand {

    private String modelName;
    private String modelType;
    private String provider;
    private String apiUrl;
    private String apiKeyRef;
    private Integer defaultDimension;
    private Integer maxTokens;
    private Integer isEnabled;
    private String description;
    private String extConfig;
    private Integer sortOrder;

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

    public Integer getIsEnabled() { return isEnabled; }
    public void setIsEnabled(Integer isEnabled) { this.isEnabled = isEnabled; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getExtConfig() { return extConfig; }
    public void setExtConfig(String extConfig) { this.extConfig = extConfig; }

    public Integer getSortOrder() { return sortOrder; }
    public void setSortOrder(Integer sortOrder) { this.sortOrder = sortOrder; }
}
