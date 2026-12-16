package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 持久化的内部回调收件箱。
 *
 * <p>同一调用方、回调类型和 callbackId 的首次业务绑定会被持久化。后续请求必须
 * 使用相同任务编码和请求摘要，才可作为幂等重试被接受。</p>
 */
@TableName("kb_callback_inbox")
public class CallbackInboxEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String callerSysId;
    private String callbackId;
    private String callbackType;
    private String taskCode;
    private String payloadDigest;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getCallerSysId() { return callerSysId; }
    public void setCallerSysId(String callerSysId) { this.callerSysId = callerSysId; }
    public String getCallbackId() { return callbackId; }
    public void setCallbackId(String callbackId) { this.callbackId = callbackId; }
    public String getCallbackType() { return callbackType; }
    public void setCallbackType(String callbackType) { this.callbackType = callbackType; }
    public String getTaskCode() { return taskCode; }
    public void setTaskCode(String taskCode) { this.taskCode = taskCode; }
    public String getPayloadDigest() { return payloadDigest; }
    public void setPayloadDigest(String payloadDigest) { this.payloadDigest = payloadDigest; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
