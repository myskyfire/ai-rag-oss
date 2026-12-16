package com.airag.application.chatbot.websearch;

import com.airag.infrastructure.entity.WebSearchProviderEntity;
import java.time.LocalDateTime;

/** 对外输出视图，永不返回 api_key 明文，只给是否已配置的标记。 */
public class WebSearchProviderVO {

    private String providerId;
    private String name;
    private String providerType;
    private String baseUrl;
    private String engineId;
    private Integer maxResults;
    private Boolean apiKeyConfigured;
    private Integer isDefault;
    private Integer isActive;
    private LocalDateTime createdAt;

    public static WebSearchProviderVO from(WebSearchProviderEntity e, boolean hasKey) {
        WebSearchProviderVO vo = new WebSearchProviderVO();
        vo.providerId = e.getProviderId();
        vo.name = e.getName();
        vo.providerType = e.getProviderType();
        vo.baseUrl = e.getBaseUrl();
        vo.engineId = e.getEngineId();
        vo.maxResults = e.getMaxResults();
        vo.apiKeyConfigured = hasKey;
        vo.isDefault = e.getIsDefault();
        vo.isActive = e.getIsActive();
        vo.createdAt = e.getCreatedAt();
        return vo;
    }

    public String getProviderId() { return providerId; }
    public String getName() { return name; }
    public String getProviderType() { return providerType; }
    public String getBaseUrl() { return baseUrl; }
    public String getEngineId() { return engineId; }
    public Integer getMaxResults() { return maxResults; }
    public Boolean getApiKeyConfigured() { return apiKeyConfigured; }
    public Integer getIsDefault() { return isDefault; }
    public Integer getIsActive() { return isActive; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
