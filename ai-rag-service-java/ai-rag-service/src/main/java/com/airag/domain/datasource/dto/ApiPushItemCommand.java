package com.airag.domain.datasource.dto;

import java.util.Map;
import jakarta.validation.constraints.Size;

/**
 * 外部系统推送单条知识条目（通用推送协议 §10.3.2）。
 *
 * <p>设计依据：{@code RAG数据同步设计文档（飞书-Jira-外部系统）.md} §10.3.2 通用推送协议</p>
 */
public class ApiPushItemCommand {

    /**
     * 外部系统稳定标识（幂等键）。
     *
     * <p>与 {@link #docKey} 二选一：业务方能自己生成 ID 时传 sourceRef；
     * 不能生成时两个都不传，服务端会生成 docKey 并在推送响应中回传，
     * 业务方保存后于后续更新请求中以 docKey（或 sourceRef）带回。</p>
     */
    @Size(max = 255, message = "sourceRef must not exceed 255 characters")
    private String sourceRef;

    /** 服务端生成或业务方保存的外部 ID，语义与 sourceRef 相同。 */
    @Size(max = 255, message = "docKey must not exceed 255 characters")
    private String docKey;

    @Size(max = 500, message = "title must not exceed 500 characters")
    private String title;

    /** 知识类型白名单：document / faq / incident / case / ticket。 */
    private String knowledgeType = "document";

    /** 入库模式：fulltext / summary / index_only。 */
    private String ingestMode = "fulltext";

    @Size(max = 2048, message = "sourceUrl must not exceed 2048 characters")
    private String sourceUrl;

    /** 正文内容（faq 类型时可作为 answer 兜底）。 */
    private String contentText;

    /** 摘要（index_only 模式时允许 contentText 为空）。 */
    @Size(max = 2000, message = "summary must not exceed 2000 characters")
    private String summary;

    /** faq 类型的问句。 */
    private String question;

    /** faq 类型的答案。 */
    private String answer;

    private Long teamId;

    /** 可见范围：team / kb / public。 */
    private String visibilityScope = "team";

    /** 外部版本号（可选，用于增量判断）。 */
    @Size(max = 64, message = "externalVersion must not exceed 64 characters")
    private String externalVersion;

    /**
     * Q2：单调同步序号（可选，按 sourceRef 递增）。
     *
     * <p>一旦某 sourceRef 使用过序号，后续推送的序号必须严格大于已接受的最大序号；
     * 小于等于的视为乱序旧数据拒收，避免旧版本覆盖新版本。未携带则不做序号校验，
     * 保持向后兼容。</p>
     */
    private Long syncSeq;

    /** 结构化扩展属性（白名单校验：最多 16 个键）。 */
    private Map<String, Object> extAttrs;

    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }

    public String getDocKey() { return docKey; }
    public void setDocKey(String docKey) { this.docKey = docKey; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getKnowledgeType() { return knowledgeType; }
    public void setKnowledgeType(String knowledgeType) { this.knowledgeType = knowledgeType; }

    public String getIngestMode() { return ingestMode; }
    public void setIngestMode(String ingestMode) { this.ingestMode = ingestMode; }

    public String getSourceUrl() { return sourceUrl; }
    public void setSourceUrl(String sourceUrl) { this.sourceUrl = sourceUrl; }

    public String getContentText() { return contentText; }
    public void setContentText(String contentText) { this.contentText = contentText; }

    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }

    public String getQuestion() { return question; }
    public void setQuestion(String question) { this.question = question; }

    public String getAnswer() { return answer; }
    public void setAnswer(String answer) { this.answer = answer; }

    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }

    public String getVisibilityScope() { return visibilityScope; }
    public void setVisibilityScope(String visibilityScope) { this.visibilityScope = visibilityScope; }

    public String getExternalVersion() { return externalVersion; }
    public void setExternalVersion(String externalVersion) { this.externalVersion = externalVersion; }
    public Long getSyncSeq() { return syncSeq; }
    public void setSyncSeq(Long syncSeq) { this.syncSeq = syncSeq; }

    public Map<String, Object> getExtAttrs() { return extAttrs; }
    public void setExtAttrs(Map<String, Object> extAttrs) { this.extAttrs = extAttrs; }
}
