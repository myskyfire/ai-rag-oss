package com.airag.domain.search.dto;

import java.util.List;

/**
 * 问答命令对象（领域层 DTO）。Controller 层 Request 转换后传入。
 */
public class AskCommand {

    private String query;
    private List<Long> kbIds;
    private Integer topK;
    private Integer contextLimit;
    private Boolean needSearchOnly;
    private Boolean needReferences;
    private SearchOverrides searchOverrides;
    /** 多轮上下文会话 ID（可选；开启 conversation 后用于注入历史与记录本轮） */
    private String conversationId;
    /** 图片提问：图片内容（base64，可带 data: 前缀）；需服务端开启 multimodal-enabled 且模型支持 vision。 */
    private String imageBase64;
    /** 图片 MIME（默认 image/png）。 */
    private String imageMime;

    public String getQuery() { return query; }
    public void setQuery(String query) { this.query = query; }
    public List<Long> getKbIds() { return kbIds; }
    public void setKbIds(List<Long> kbIds) { this.kbIds = kbIds; }
    public Integer getTopK() { return topK; }
    public void setTopK(Integer topK) { this.topK = topK; }
    public Integer getContextLimit() { return contextLimit; }
    public void setContextLimit(Integer contextLimit) { this.contextLimit = contextLimit; }
    public Boolean getNeedSearchOnly() { return needSearchOnly; }
    public void setNeedSearchOnly(Boolean needSearchOnly) { this.needSearchOnly = needSearchOnly; }
    public Boolean getNeedReferences() { return needReferences; }
    public void setNeedReferences(Boolean needReferences) { this.needReferences = needReferences; }
    public SearchOverrides getSearchOverrides() { return searchOverrides; }
    public void setSearchOverrides(SearchOverrides searchOverrides) { this.searchOverrides = searchOverrides; }
    public String getConversationId() { return conversationId; }
    public void setConversationId(String conversationId) { this.conversationId = conversationId; }
    public String getImageBase64() { return imageBase64; }
    public void setImageBase64(String imageBase64) { this.imageBase64 = imageBase64; }
    public String getImageMime() { return imageMime; }
    public void setImageMime(String imageMime) { this.imageMime = imageMime; }
}
