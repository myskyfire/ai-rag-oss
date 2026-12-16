package com.airag.domain.tuning.service;

import cn.hutool.core.util.IdUtil;
import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.tuning.dto.CreateTuningTaskCommand;
import com.airag.domain.tuning.dto.TuningTaskCallbackCommand;
import com.airag.domain.tuning.vo.TuningTaskVO;
import com.airag.infrastructure.entity.EvalCaseEntity;
import com.airag.infrastructure.entity.EvalDatasetEntity;
import com.airag.infrastructure.entity.TuningTaskEntity;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.repository.EvalCaseRepository;
import com.airag.infrastructure.repository.EvalDatasetRepository;
import com.airag.infrastructure.repository.TuningTaskRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 参数微调实验领域服务（自动化参数搜索，评测设计文档 §10 三期）。
 *
 * <p>流程：创建任务（快照数据集用例 + 搜索空间校验）→ 触发 Python TuningRunner
 * （每个 trial 一组参数跑全部用例，加权目标分）→ 回调写回最优参数与全部试验结果。</p>
 */
@Service
public class TuningDomainService {

    private static final Logger LOGGER = LoggerFactory.getLogger(TuningDomainService.class);

    /** 支持搜索的参数白名单（与 Python TuningRunner._SUPPORTED_PARAMS 保持一致） */
    private static final List<String> SUPPORTED_PARAMS = List.of("top_k", "search_mode");

    private final TuningTaskRepository tuningTaskRepository;
    private final EvalDatasetRepository evalDatasetRepository;
    private final EvalCaseRepository evalCaseRepository;
    private final PythonServiceGateway pythonServiceGateway;

    public TuningDomainService(TuningTaskRepository tuningTaskRepository,
                               EvalDatasetRepository evalDatasetRepository,
                               EvalCaseRepository evalCaseRepository,
                               PythonServiceGateway pythonServiceGateway) {
        this.tuningTaskRepository = tuningTaskRepository;
        this.evalDatasetRepository = evalDatasetRepository;
        this.evalCaseRepository = evalCaseRepository;
        this.pythonServiceGateway = pythonServiceGateway;
    }

    /**
     * 创建并触发微调任务。
     */
    public TuningTaskVO createTask(CreateTuningTaskCommand command, Long userId) {
        EvalDatasetEntity dataset = evalDatasetRepository.findById(command.getDatasetId());
        if (dataset == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "数据集不存在");
        }
        List<EvalCaseEntity> cases = evalCaseRepository.findByDatasetId(dataset.getId());
        if (cases == null || cases.isEmpty()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "数据集无评测用例，无法微调");
        }
        validateSearchSpace(command.getSearchSpace());

        int nTrials = command.getNTrials() != null ? command.getNTrials() : 10;
        if (nTrials < 1 || nTrials > 100) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "试验次数须在 1-100 之间");
        }

        String taskCode = "TUNE-" + IdUtil.fastSimpleUUID().substring(0, 12).toUpperCase();
        TuningTaskEntity entity = new TuningTaskEntity();
        entity.setTaskCode(taskCode);
        entity.setDatasetId(command.getDatasetId());
        entity.setKbId(command.getKbId() != null ? command.getKbId() : dataset.getKbId());
        entity.setSearchSpace(command.getSearchSpace());
        entity.setNTrials(nTrials);
        entity.setTaskStatus("running");
        entity.setCompletedTrials(0);
        entity.setCreatedBy(userId);
        entity.setCreatedAt(LocalDateTime.now());
        tuningTaskRepository.insert(entity);

        LOGGER.info("【微调】任务已创建 | taskCode={} | datasetId={} | nTrials={} | cases={}",
                taskCode, command.getDatasetId(), nTrials, cases.size());

        if (!triggerPythonExecution(taskCode, entity, cases)) {
            entity.setTaskStatus("failed");
            entity.setErrorMessage("触发 Python 微调执行失败");
            entity.setFinishedAt(LocalDateTime.now());
            tuningTaskRepository.updateById(entity);
        }
        return toVO(entity);
    }

    /**
     * 校验搜索空间 JSON：至少含一个白名单参数的合法定义。
     */
    private void validateSearchSpace(String searchSpace) {
        if (searchSpace == null || searchSpace.isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "搜索空间不能为空");
        }
        Map<String, Object> space;
        try {
            space = JSONUtil.parseObj(searchSpace);
        } catch (Exception e) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "搜索空间不是合法 JSON 对象");
        }
        boolean hasValid = false;
        for (Map.Entry<String, Object> entry : space.entrySet()) {
            if (!(entry.getValue() instanceof cn.hutool.json.JSONObject spec)) {
                continue;
            }
            String type = spec.getStr("type");
            boolean valid = ("int".equals(type) || "float".equals(type))
                    && spec.get("low") != null && spec.get("high") != null
                || "categorical".equals(type) && spec.getJSONArray("choices") != null
                    && !spec.getJSONArray("choices").isEmpty();
            if (valid) {
                hasValid = true;
                if (!SUPPORTED_PARAMS.contains(entry.getKey())) {
                    LOGGER.warn("【微调】搜索空间参数 {} 不在支持白名单 {}，将被 Python 侧忽略",
                            entry.getKey(), SUPPORTED_PARAMS);
                }
            }
        }
        if (!hasValid) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "搜索空间无有效参数定义（支持 " + SUPPORTED_PARAMS + "，类型 int/float/categorical）");
        }
    }

    /**
     * 触发 Python 执行微调任务（fire-and-forget）。
     */
    private boolean triggerPythonExecution(String taskCode, TuningTaskEntity entity,
                                            List<EvalCaseEntity> cases) {
        try {
            List<Map<String, Object>> caseMaps = new ArrayList<>();
            for (EvalCaseEntity c : cases) {
                Map<String, Object> caseMap = new LinkedHashMap<>();
                caseMap.put("case_id", c.getId());
                caseMap.put("question", c.getQuestion());
                caseMap.put("expected_doc_ids", c.getExpectedDocIds());
                caseMap.put("expected_chunk_ids", c.getExpectedChunkIds());
                caseMaps.add(caseMap);
            }
            pythonServiceGateway.tuningExecute(
                taskCode, entity.getDatasetId(), entity.getKbId(),
                entity.getSearchSpace(), entity.getNTrials(), caseMaps);
            return true;
        } catch (Exception e) {
            LOGGER.error("【微调】触发 Python 执行失败 | taskCode={}", taskCode, e);
            return false;
        }
    }

    /**
     * 处理 Python 回调（微调完成/失败）。
     */
    public void handleCallback(TuningTaskCallbackCommand command) {
        TuningTaskEntity entity = tuningTaskRepository.findByTaskCode(command.getTaskCode());
        if (entity == null) {
            LOGGER.warn("【微调】回调的任务不存在 | taskCode={}", command.getTaskCode());
            return;
        }
        if (!"running".equals(entity.getTaskStatus())) {
            LOGGER.info("【微调】重复回调忽略 | taskCode={} | status={}",
                    command.getTaskCode(), entity.getTaskStatus());
            return;
        }

        entity.setTaskStatus(command.getTaskStatus());
        entity.setCompletedTrials(command.getCompletedTrials() != null
                ? command.getCompletedTrials() : 0);
        if ("completed".equals(command.getTaskStatus())) {
            entity.setBestParams(JSONUtil.toJsonStr(command.getBestParams()));
            entity.setBestScore(command.getBestScore());
            entity.setTrialResults(JSONUtil.toJsonStr(command.getTrialResults() != null
                    ? command.getTrialResults() : Collections.emptyList()));
        } else {
            entity.setErrorMessage(command.getErrorMessage());
        }
        entity.setFinishedAt(LocalDateTime.now());
        tuningTaskRepository.updateById(entity);

        LOGGER.info("【微调】回调处理完成 | taskCode={} | status={} | bestScore={} | bestParams={}",
                command.getTaskCode(), command.getTaskStatus(),
                command.getBestScore(), command.getBestParams());
    }

    /**
     * 任务详情。
     */
    public TuningTaskVO getTaskDetail(Long taskId) {
        TuningTaskEntity entity = tuningTaskRepository.findById(taskId);
        if (entity == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "微调任务不存在");
        }
        return toVO(entity);
    }

    /**
     * 任务分页列表。
     */
    public Map<String, Object> listTasks(int pageNo, int pageSize) {
        var page = tuningTaskRepository.selectPage(pageNo, pageSize);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (TuningTaskEntity entity : page.getRecords()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", entity.getId());
            row.put("taskCode", entity.getTaskCode());
            row.put("datasetId", entity.getDatasetId());
            row.put("kbId", entity.getKbId());
            row.put("nTrials", entity.getNTrials());
            row.put("taskStatus", entity.getTaskStatus());
            row.put("bestScore", entity.getBestScore());
            row.put("bestParams", entity.getBestParams());
            row.put("completedTrials", entity.getCompletedTrials());
            row.put("createdAt", entity.getCreatedAt());
            row.put("finishedAt", entity.getFinishedAt());
            rows.add(row);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", page.getTotal());
        result.put("pageNo", pageNo);
        result.put("pageSize", pageSize);
        result.put("records", rows);
        return result;
    }

    private TuningTaskVO toVO(TuningTaskEntity entity) {
        TuningTaskVO vo = new TuningTaskVO();
        vo.setId(entity.getId());
        vo.setTaskCode(entity.getTaskCode());
        vo.setDatasetId(entity.getDatasetId());
        vo.setKbId(entity.getKbId());
        vo.setSearchSpace(entity.getSearchSpace());
        vo.setNTrials(entity.getNTrials());
        vo.setTaskStatus(entity.getTaskStatus());
        vo.setBestParams(entity.getBestParams());
        vo.setBestScore(entity.getBestScore());
        vo.setCompletedTrials(entity.getCompletedTrials());
        vo.setTrialResults(entity.getTrialResults());
        vo.setErrorMessage(entity.getErrorMessage());
        vo.setCreatedAt(entity.getCreatedAt());
        vo.setFinishedAt(entity.getFinishedAt());
        return vo;
    }
}
