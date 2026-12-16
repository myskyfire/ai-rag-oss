package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

@TableName("chat_session")
public class ChatSessionEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String sessionId;
    private Long kbId;
    private Long userId;
    private String title;
    private String status;
    private String scopeKbIds;      // JSON: 会话槽位 — 知识库 ID 列表
    private String scopeTopic;      // 会话槽位 — 主题
    private String scopeSearchType; // 会话槽位 — 搜索类型
    private Integer messageCount;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getScopeKbIds() { return scopeKbIds; }
    public void setScopeKbIds(String scopeKbIds) { this.scopeKbIds = scopeKbIds; }
    public String getScopeTopic() { return scopeTopic; }
    public void setScopeTopic(String scopeTopic) { this.scopeTopic = scopeTopic; }
    public String getScopeSearchType() { return scopeSearchType; }
    public void setScopeSearchType(String scopeSearchType) { this.scopeSearchType = scopeSearchType; }
    public Integer getMessageCount() { return messageCount; }
    public void setMessageCount(Integer messageCount) { this.messageCount = messageCount; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
