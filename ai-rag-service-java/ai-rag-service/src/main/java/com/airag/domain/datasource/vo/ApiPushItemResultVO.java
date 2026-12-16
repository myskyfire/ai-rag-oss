package com.airag.domain.datasource.vo;

/**
 * API 推送受理后回传的条目身份。
 *
 * <p>业务方若不自己生成 ID，应保存 {@code docKey}，后续更新时以
 * {@code docKey}（或等价的 {@code sourceRef}）再次推送即可命中同一文档。</p>
 */
public class ApiPushItemResultVO {

    private String sourceRef;
    private String docKey;

    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }

    public String getDocKey() { return docKey; }
    public void setDocKey(String docKey) { this.docKey = docKey; }
}
