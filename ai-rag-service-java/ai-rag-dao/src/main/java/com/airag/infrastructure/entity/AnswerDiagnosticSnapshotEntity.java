package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

@TableName("kb_answer_diagnostic_snapshot")
public class AnswerDiagnosticSnapshotEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long provenanceId;
    private Long queryLogId;
    private String schemaVersion;
    private String checksum;
    private String summaryJson;
    private LocalDateTime createdAt;
    public Long getId(){return id;} public void setId(Long v){id=v;}
    public Long getProvenanceId(){return provenanceId;} public void setProvenanceId(Long v){provenanceId=v;}
    public Long getQueryLogId(){return queryLogId;} public void setQueryLogId(Long v){queryLogId=v;}
    public String getSchemaVersion(){return schemaVersion;} public void setSchemaVersion(String v){schemaVersion=v;}
    public String getChecksum(){return checksum;} public void setChecksum(String v){checksum=v;}
    public String getSummaryJson(){return summaryJson;} public void setSummaryJson(String v){summaryJson=v;}
    public LocalDateTime getCreatedAt(){return createdAt;} public void setCreatedAt(LocalDateTime v){createdAt=v;}
}
