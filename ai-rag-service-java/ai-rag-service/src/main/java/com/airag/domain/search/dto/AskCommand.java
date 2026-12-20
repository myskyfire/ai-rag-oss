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
    /** 图片提问（单图，向后兼容）：图片内容（base64，可带 data: 前缀）。 */
    private String imageBase64;
    /** 图片 MIME（默认 image/png）。 */
    private String imageMime;
    /** 图片提问（多图）：优先于单图字段。 */
    private List<ImageInput> images;
    /** 图文问答模式：image_only=只看图不查库；ocr_rag=OCR 后检索（默认）。 */
    private String imageMode;
    /** 是否执行查询侧 OCR（默认 true；image_only 忽略）。 */
    private Boolean ocrEnabled;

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
    public List<ImageInput> getImages() { return images; }
    public void setImages(List<ImageInput> images) { this.images = images; }
    public String getImageMode() { return imageMode; }
    public void setImageMode(String imageMode) { this.imageMode = imageMode; }
    public Boolean getOcrEnabled() { return ocrEnabled; }
    public void setOcrEnabled(Boolean ocrEnabled) { this.ocrEnabled = ocrEnabled; }
}
