package com.airag.application.eval;

import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.PageVO;
import com.airag.domain.eval.dto.AddCaseCommand;
import com.airag.domain.eval.dto.ImportFromLogsCommand;
import com.airag.domain.eval.service.EvalDomainService;
import com.airag.domain.eval.vo.EvalCaseVO;
import com.airag.infrastructure.entity.EvalCandidateEntity;
import com.airag.infrastructure.entity.QueryLogEntity;
import com.airag.infrastructure.repository.EvalCandidateRepository;
import com.airag.infrastructure.repository.QueryLogRepository;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

/**
 * 评测候选池：自动发现只创建候选，人工审核后才能转正式用例。
 */
@Component
public class EvalCandidateUseCase {
    private final EvalCandidateRepository candidateRepository;
    private final QueryLogRepository queryLogRepository;
    private final EvalDomainService evalDomainService;

    public EvalCandidateUseCase(EvalCandidateRepository candidateRepository, QueryLogRepository queryLogRepository, EvalDomainService evalDomainService) {
        this.candidateRepository = candidateRepository;
        this.queryLogRepository = queryLogRepository;
        this.evalDomainService = evalDomainService;
    }

    public EvalCandidateEntity createFromQueryLog(Long queryLogId, String reasonCode) {
        QueryLogEntity log = queryLogRepository.findById(queryLogId);
        if (log == null) throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "查询日志不存在");
        if (log.getQueryText() == null || log.getQueryText().isBlank())
            throw new BizException(ErrorCodes.UNPROCESSABLE, "候选缺少查询文本");
        String normalized = log.getQueryText().trim().toLowerCase().replaceAll("\\s+", " ");
        EvalCandidateEntity c = new EvalCandidateEntity();
        c.setKbId(log.getKbId());
        c.setCandidateType("query_log");
        c.setQueryLogId(log.getId());
        c.setQuestionFingerprint(DigestUtil.sha256Hex(normalized));
        c.setReasonCode(reasonCode == null ? "manual_review" : reasonCode);
        Map<String, Object> reason = new LinkedHashMap<>();
        reason.put("resultCount", log.getResultCount());
        reason.put("groundingStatus", log.getAnswerGroundingStatus());
        c.setReasonJson(JSONUtil.toJsonStr(reason));
        c.setSuggestedDocIds(log.getTopResultIds());
        c.setSuggestedChunkIds(log.getTopChunkIds());
        c.setTriageStatus("new");
        c.setDedupeKey((log.getKbId() == null ? "global" : log.getKbId()) + ":" + c.getCandidateType() + ":" + c.getReasonCode() + ":" + c.getQuestionFingerprint());
        c.setOccurrenceCount(1);
        c.setCreatedAt(LocalDateTime.now());
        c.setUpdatedAt(LocalDateTime.now());
        return candidateRepository.upsert(c);
    }

    /**
     * 从查询日志批量发现候选（P0-2）。
     *
     * <p>关键：日志的 topResultIds/topChunkIds 只作为 suggested 线索写入候选池，
     * 绝不写进正式用例的 expected——避免「拿模型输出当标答再考模型」的自我标注污染。
     * 候选需经人工审核、显式填写期望答案/证据后，才能通过 convert() 转正式用例。</p>
     *
     * @return 新增/更新的候选数
     */
    public int discoverFromLogs(ImportFromLogsCommand command) {
        int maxCases = command.getMaxCases() != null ? command.getMaxCases() : 100;
        int minResultCount = command.getMinResultCount() != null ? command.getMinResultCount() : 1;
        List<QueryLogEntity> logs = queryLogRepository.findAllForEval(
            command.getKbId(), command.getQueryType(),
            command.getDateStart(), command.getDateEnd(), maxCases, minResultCount);

        int discovered = 0;
        for (QueryLogEntity log : logs) {
            if (discovered >= maxCases) break;
            if (log.getQueryText() == null || log.getQueryText().isBlank()) continue;
            // 零结果 / 低命中优先作为候选，reasonCode 记录发现原因
            String reasonCode = (log.getZeroResult() != null && log.getZeroResult())
                ? "zero_result" : "low_coverage";
            createFromQueryLog(log.getId(), reasonCode);
            discovered++;
        }
        return discovered;
    }

    public PageVO<EvalCandidateEntity> list(String status, Long kbId, int pageNo, int pageSize) {
        return candidateRepository.page(status, kbId, pageNo, pageSize);
    }

    public EvalCandidateEntity get(Long id) {
        EvalCandidateEntity c = candidateRepository.findById(id);
        if (c == null) throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "评测候选不存在");
        return c;
    }

    public void triage(Long id, String status, Long reviewerId, String reason) {
        if (status == null || !java.util.Set.of("reviewing", "accepted", "rejected", "merged").contains(status))
            throw new BizException(ErrorCodes.BAD_REQUEST, "无效候选审核状态");
        get(id);
        candidateRepository.triage(id, status, reviewerId, reason);
    }

    public EvalCaseVO convert(Long id, Long datasetId, AddCaseCommand command) {
        EvalCandidateEntity c = get(id);
        if (!"accepted".equals(c.getTriageStatus()))
            throw new BizException(ErrorCodes.UNPROCESSABLE, "仅已接受候选可转评测用例");
        if (command.getExpectedAnswer() == null && (command.getExpectedChunkIds() == null || command.getExpectedChunkIds().isBlank()))
            throw new BizException(ErrorCodes.BAD_REQUEST, "转换需由审核人明确填写期望答案或期望证据");
        EvalCaseVO result = evalDomainService.addCase(datasetId, command);
        candidateRepository.bindCase(id, datasetId, result.getId());
        return result;
    }
}
