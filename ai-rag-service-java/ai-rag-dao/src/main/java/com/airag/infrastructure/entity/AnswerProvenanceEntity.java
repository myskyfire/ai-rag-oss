package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

@TableName("kb_answer_provenance")
public class AnswerProvenanceEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long queryLogId;
    private String traceId;
    private Long userId;
    private Long kbId;
    private String schemaVersion;
    private String groundingStatus;
    private Double citationCoverage;
    private Long promptVersionId;
    private String modelCode;
    private String contextFingerprint;
    private String citationsJson;
    private LocalDateTime createdAt;
    public Long getId(){return id;} public void setId(Long v){id=v;}
    public Long getQueryLogId(){return queryLogId;} public void setQueryLogId(Long v){queryLogId=v;}
    public String getTraceId(){return traceId;} public void setTraceId(String v){traceId=v;}
    public Long getUserId(){return userId;} public void setUserId(Long v){userId=v;}
    public Long getKbId(){return kbId;} public void setKbId(Long v){kbId=v;}
    public String getSchemaVersion(){return schemaVersion;} public void setSchemaVersion(String v){schemaVersion=v;}
    public String getGroundingStatus(){return groundingStatus;} public void setGroundingStatus(String v){groundingStatus=v;}
    public Double getCitationCoverage(){return citationCoverage;} public void setCitationCoverage(Double v){citationCoverage=v;}
    public Long getPromptVersionId(){return promptVersionId;} public void setPromptVersionId(Long v){promptVersionId=v;}
    public String getModelCode(){return modelCode;} public void setModelCode(String v){modelCode=v;}
    public String getContextFingerprint(){return contextFingerprint;} public void setContextFingerprint(String v){contextFingerprint=v;}
    public String getCitationsJson(){return citationsJson;} public void setCitationsJson(String v){citationsJson=v;}
    public LocalDateTime getCreatedAt(){return createdAt;} public void setCreatedAt(LocalDateTime v){createdAt=v;}
}
