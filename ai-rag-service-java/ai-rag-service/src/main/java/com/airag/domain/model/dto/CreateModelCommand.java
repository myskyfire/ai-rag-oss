package com.airag.domain.model.dto;

/**
 * 创建模型命令。
 *
 * <p>P2 预留。</p>
 */
public class CreateModelCommand {

    /** 归属团队 ID（可选；不传则取当前登录用户团队。admin/无上下文落全局=0） */
    private Long teamId;
    /** 归属用户 ID（可选；>0 表示用户私有，默认 0=团队级） */
    private Long userId;
    /** 模型来源：team=团队自带Key(默认)，trial=平台试用；仅平台管理员可创建 trial */
    private String source;

    private String modelCode;
    private String modelName;
    private String modelType;
    private String provider;
    private String apiUrl;
    private String apiKeyRef;
    private Integer defaultDimension;
    private Integer maxTokens;
    private String description;
    private String extConfig;
    private Integer sortOrder;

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

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getExtConfig() { return extConfig; }
    public void setExtConfig(String extConfig) { this.extConfig = extConfig; }

    public Integer getSortOrder() { return sortOrder; }
    public void setSortOrder(Integer sortOrder) { this.sortOrder = sortOrder; }
}
