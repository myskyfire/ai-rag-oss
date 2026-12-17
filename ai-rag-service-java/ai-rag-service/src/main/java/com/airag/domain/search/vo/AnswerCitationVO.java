package com.airag.domain.search.vo;

/**
 * 问答回答中经服务端校验的证据引用。
 *
 * <p>{@code citationKey} 由服务端在构建上下文时分配（S1、S2……），只有本次授权上下文
 * 内存在的键才会被标记为有效。引用存在表示答案与检索证据建立了链接，不表示事实已被
 * 语义验证。</p>
 */
public class AnswerCitationVO {

    private String citationKey;
    private String itemId;
    private String chunkId;
    private String kbId;
    private String title;
    private String snippet;
    private String sourceType;
    private String sourceRef;
    private String sourceUrl;
    private Integer sourcePage;
    /** 单元格级引用（如 `系统清单!B3`），由解析器在表格文本中埋点后提取 */
    private String cellRef;
    private Integer rank;
    private Double score;
    private Boolean valid;
    private String availability;

    public String getCitationKey() { return citationKey; }
    public void setCitationKey(String citationKey) { this.citationKey = citationKey; }
    public String getItemId() { return itemId; }
    public void setItemId(String itemId) { this.itemId = itemId; }
    public String getChunkId() { return chunkId; }
    public void setChunkId(String chunkId) { this.chunkId = chunkId; }
    public String getKbId() { return kbId; }
    public void setKbId(String kbId) { this.kbId = kbId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getSnippet() { return snippet; }
    public void setSnippet(String snippet) { this.snippet = snippet; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }
    public String getSourceUrl() { return sourceUrl; }
    public void setSourceUrl(String sourceUrl) { this.sourceUrl = sourceUrl; }
    public Integer getSourcePage() { return sourcePage; }
    public void setSourcePage(Integer sourcePage) { this.sourcePage = sourcePage; }
    public String getCellRef() { return cellRef; }
    public void setCellRef(String cellRef) { this.cellRef = cellRef; }
    public Integer getRank() { return rank; }
    public void setRank(Integer rank) { this.rank = rank; }
    public Double getScore() { return score; }
    public void setScore(Double score) { this.score = score; }
    public Boolean getValid() { return valid; }
    public void setValid(Boolean valid) { this.valid = valid; }
    public String getAvailability() { return availability; }
    public void setAvailability(String availability) { this.availability = availability; }
}
