package com.airag.controller;

import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.permission.service.PermissionCheckService;
import com.airag.infrastructure.entity.AnswerDiagnosticSnapshotEntity;
import com.airag.infrastructure.entity.AnswerProvenanceEntity;
import com.airag.infrastructure.entity.AnswerProvenanceSourceEntity;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.QueryLogEntity;
import com.airag.infrastructure.repository.AnswerProvenanceRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.QueryLogRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 受控问答证据溯源与诊断读取接口。 */
@RestController
@RequestMapping("/rag/ask")
public class AnswerProvenanceController {
    private final QueryLogRepository queryLogRepository;
    private final AnswerProvenanceRepository provenanceRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final PermissionCheckService permissionCheckService;

    public AnswerProvenanceController(QueryLogRepository queryLogRepository,
                                      AnswerProvenanceRepository provenanceRepository,
                                      KnowledgeBaseRepository knowledgeBaseRepository,
                                      PermissionCheckService permissionCheckService) {
        this.queryLogRepository = queryLogRepository;
        this.provenanceRepository = provenanceRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.permissionCheckService = permissionCheckService;
    }

    @GetMapping("/{queryLogId}/provenance")
    public ApiResponse<Map<String, Object>> provenance(@PathVariable Long queryLogId) {
        QueryLogEntity queryLog = requireAuthorizedQueryLog(queryLogId);
        AnswerProvenanceEntity provenance = provenanceRepository.findByQueryLogId(queryLogId);
        if (provenance == null) throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "问答证据溯源尚不可用");
        List<AnswerProvenanceSourceEntity> sources = provenanceRepository.findSources(provenance.getId());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("queryLogId", queryLog.getId());
        result.put("groundingStatus", provenance.getGroundingStatus());
        result.put("citationCoverage", provenance.getCitationCoverage());
        result.put("citations", sources.stream().map(this::sourceView).toList());
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /** 诊断仅用于分析/比较，明确不是历史答案确定性 replay。 */
    @GetMapping("/{queryLogId}/diagnostics")
    public ApiResponse<Map<String, Object>> diagnostics(@PathVariable Long queryLogId) {
        requireAuthorizedQueryLog(queryLogId);
        AnswerDiagnosticSnapshotEntity snapshot = provenanceRepository.findDiagnosticByQueryLogId(queryLogId);
        if (snapshot == null) throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "问答诊断快照尚不可用");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("queryLogId", queryLogId);
        result.put("schemaVersion", snapshot.getSchemaVersion());
        result.put("checksum", snapshot.getChecksum());
        result.put("summary", JSONUtil.parseObj(snapshot.getSummaryJson()));
        result.put("replaySupported", false);
        result.put("notice", "该快照用于诊断和执行差异比较，不保证可重现历史检索顺序或模型回答。");
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    @GetMapping("/diagnostics/compare")
    public ApiResponse<Map<String, Object>> compare(@RequestParam Long leftQueryLogId,
                                                    @RequestParam Long rightQueryLogId) {
        requireAuthorizedQueryLog(leftQueryLogId);
        requireAuthorizedQueryLog(rightQueryLogId);
        AnswerDiagnosticSnapshotEntity left = provenanceRepository.findDiagnosticByQueryLogId(leftQueryLogId);
        AnswerDiagnosticSnapshotEntity right = provenanceRepository.findDiagnosticByQueryLogId(rightQueryLogId);
        if (left == null || right == null) throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "比较所需诊断快照不存在");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("left", JSONUtil.parseObj(left.getSummaryJson()));
        result.put("right", JSONUtil.parseObj(right.getSummaryJson()));
        result.put("sameChecksum", left.getChecksum().equals(right.getChecksum()));
        result.put("replaySupported", false);
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    private QueryLogEntity requireAuthorizedQueryLog(Long queryLogId) {
        QueryLogEntity queryLog = queryLogRepository.findById(queryLogId);
        if (queryLog == null) throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "查询日志不存在");
        if (queryLog.getKbId() == null) throw new BizException(ErrorCodes.FORBIDDEN, "缺少知识库范围，拒绝读取证据溯源");
        KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(queryLog.getKbId());
        if (kb == null) throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "知识库不存在");
        permissionCheckService.requireAccess("kb", kb.getId(), kb.getVisibilityScope(), kb.getTeamId(), kb.getOwnerId());
        return queryLog;
    }

    private Map<String, Object> sourceView(AnswerProvenanceSourceEntity source) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("citationKey", source.getCitationKey());
        result.put("itemId", source.getItemId());
        result.put("chunkId", source.getChunkId());
        result.put("rank", source.getRankNo());
        result.put("score", source.getScore());
        result.put("validity", source.getValidity());
        result.put("descriptor", JSONUtil.parseObj(source.getSourceDescriptorJson()));
        return result;
    }
}
