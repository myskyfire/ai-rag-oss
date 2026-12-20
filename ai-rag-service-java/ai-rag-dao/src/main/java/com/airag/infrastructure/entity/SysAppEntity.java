package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 接入应用实体，对应 sys_app 表（团队级）。
 *
 * <p>替代 CrossSystemProperties.SystemConfig 的静态配置：一个应用代表一个外部系统，
 * 持有 client 凭据、绑定一把团队 API Key、并可声明可访问的知识库范围。</p>
 */
@TableName("sys_app")
public class SysAppEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long teamId;
    private String systemId;
    private String systemName;
    private String description;
    /** active / disabled */
    private String status;
    private String clientId;
    /** clientSecret 的 SHA-256 哈希，明文仅在创建/轮换时返回一次 */
    private String clientSecretHash;
    /** 验签密钥引用（指向密钥管理环，不存明文） */
    private String jwtSecretRef;
    /** 绑定的 kb_api_key.id，撤销即切断该应用接入 */
    private Long apiKeyId;
    /** 可访问知识库白名单，逗号分隔；null=全部 */
    private String kbIds;
    private Long createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    /** 瞬态：创建/轮换当次回传的 clientSecret 明文，不落库 */
    @TableField(exist = false)
    private String clientSecretRaw;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTeamId() { return teamId; }
    public void setTeamId(Long teamId) { this.teamId = teamId; }
    public String getSystemId() { return systemId; }
    public void setSystemId(String systemId) { this.systemId = systemId; }
    public String getSystemName() { return systemName; }
    public void setSystemName(String systemName) { this.systemName = systemName; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getClientId() { return clientId; }
    public void setClientId(String clientId) { this.clientId = clientId; }
    public String getClientSecretHash() { return clientSecretHash; }
    public void setClientSecretHash(String clientSecretHash) { this.clientSecretHash = clientSecretHash; }
    public String getJwtSecretRef() { return jwtSecretRef; }
    public void setJwtSecretRef(String jwtSecretRef) { this.jwtSecretRef = jwtSecretRef; }
    public Long getApiKeyId() { return apiKeyId; }
    public void setApiKeyId(Long apiKeyId) { this.apiKeyId = apiKeyId; }
    public String getKbIds() { return kbIds; }
    public void setKbIds(String kbIds) { this.kbIds = kbIds; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public String getClientSecretRaw() { return clientSecretRaw; }
    public void setClientSecretRaw(String clientSecretRaw) { this.clientSecretRaw = clientSecretRaw; }
}
