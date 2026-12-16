package com.airag.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.airag.infrastructure.entity.StructuredSourcePublicationEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface StructuredSourcePublicationMapper extends BaseMapper<StructuredSourcePublicationEntity> {

    @Insert("INSERT IGNORE INTO kb_structured_source_publication "
            + "(caller_sys_id, kb_id, source_namespace, source_ref, idempotency_key, request_digest, "
            + "source_type, template_id, template_version, input_format, publication_status, body_status, "
            + "relationship_status, anchor_status, graph_retry_count, trace_id) "
            + "VALUES (#{callerSysId}, #{kbId}, #{sourceNamespace}, #{sourceRef}, #{idempotencyKey}, #{requestDigest}, "
            + "#{sourceType}, #{templateId}, #{templateVersion}, #{inputFormat}, 'processing', 'pending', "
            + "'pending', 'pending', 0, #{traceId})")
    int insertIfAbsent(@Param("callerSysId") String callerSysId,
                       @Param("kbId") Long kbId,
                       @Param("sourceNamespace") String sourceNamespace,
                       @Param("sourceRef") String sourceRef,
                       @Param("idempotencyKey") String idempotencyKey,
                       @Param("requestDigest") String requestDigest,
                       @Param("sourceType") String sourceType,
                       @Param("templateId") String templateId,
                       @Param("templateVersion") String templateVersion,
                       @Param("inputFormat") String inputFormat,
                       @Param("traceId") String traceId);
}
