package com.airag.controller.request;

import com.airag.domain.search.dto.ImageInput;
import com.airag.domain.search.dto.SearchOverrides;
import java.util.List;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Size;

public class AskRequest {

    /** 文字问题；图文问答下可为空，但要求文字与图片至少提供一个（见 hasQuestionInput）。 */
    @Size(max = 500, message = "query length must be <= 500")
    private String query;

    private List<Long> kbIds;

    private Integer topK;

    private Integer contextLimit;

    private Boolean needSearchOnly;

    private Boolean needReferences;

    @Valid
    private SearchOverrides searchOverrides;

    /** 多轮上下文会话 ID（可选；需在服务端开启 conversation 后才生效）。 */
    @Size(max = 64, message = "conversationId length must be <= 64")
    private String conversationId;

    /** 图片提问（单图，向后兼容）：base64（可带 data URI 前缀）；需服务端开启 multimodal-enabled。 */
    private String imageBase64;
    private String imageMime;

    /** 图片提问（多图）：base64 列表，优先于单图字段；单轮图片数受服务端上限约束。 */
    private List<ImageInput> images;

    /**
     * 图文问答模式：image_only=只看图不查库；ocr_rag=OCR 文字并入检索（默认）。
     * 为空时按 ocr_rag 处理，保持既有行为。
     */
    private String imageMode;

    /** 是否对图片执行查询侧 OCR（默认 true；image_only 模式下忽略）。 */
    private Boolean ocrEnabled;

    /** 文字或图片至少提供一个。 */
    @AssertTrue(message = "query 与 images 至少提供一个")
    public boolean isHasQuestionInput() {
        boolean hasText = query != null && !query.isBlank();
        boolean hasImage = (imageBase64 != null && !imageBase64.isBlank())
                || (images != null && !images.isEmpty());
        return hasText || hasImage;
    }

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
