package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

@TableName("kb_answer_provenance_source")
public class AnswerProvenanceSourceEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long provenanceId;
    private String citationKey;
    private Long itemId;
    private String chunkId;
    private Long kbId;
    private Integer rankNo;
    private Double score;
    private String sourceDescriptorJson;
    private String contentFingerprint;
    private String validity;
    private LocalDateTime createdAt;
    public Long getId(){return id;} public void setId(Long v){id=v;}
    public Long getProvenanceId(){return provenanceId;} public void setProvenanceId(Long v){provenanceId=v;}
    public String getCitationKey(){return citationKey;} public void setCitationKey(String v){citationKey=v;}
    public Long getItemId(){return itemId;} public void setItemId(Long v){itemId=v;}
    public String getChunkId(){return chunkId;} public void setChunkId(String v){chunkId=v;}
    public Long getKbId(){return kbId;} public void setKbId(Long v){kbId=v;}
    public Integer getRankNo(){return rankNo;} public void setRankNo(Integer v){rankNo=v;}
    public Double getScore(){return score;} public void setScore(Double v){score=v;}
    public String getSourceDescriptorJson(){return sourceDescriptorJson;} public void setSourceDescriptorJson(String v){sourceDescriptorJson=v;}
    public String getContentFingerprint(){return contentFingerprint;} public void setContentFingerprint(String v){contentFingerprint=v;}
    public String getValidity(){return validity;} public void setValidity(String v){validity=v;}
    public LocalDateTime getCreatedAt(){return createdAt;} public void setCreatedAt(LocalDateTime v){createdAt=v;}
}
