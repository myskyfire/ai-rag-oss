package com.airag.domain.eval.service;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.PageVO;
import com.airag.domain.eval.dto.AddCaseCommand;
import com.airag.domain.eval.dto.CreateDatasetCommand;
import com.airag.domain.eval.dto.CreateTaskCommand;
import com.airag.domain.eval.dto.EvalTaskCallbackCommand;
import com.airag.domain.eval.dto.ImportFromLogsCommand;
import com.airag.domain.eval.dto.ImportGoldCommand;
import com.airag.domain.eval.vo.EvalCaseVO;
import com.airag.domain.eval.vo.EvalDatasetVO;
import com.airag.domain.eval.vo.EvalResultVO;
import com.airag.domain.eval.vo.EvalTaskVO;
import com.airag.domain.kb.service.KnowledgeBaseDomainService;
import com.airag.domain.kb.vo.KbConfigVO;
import com.airag.domain.model.service.ModelDomainService;
import com.airag.domain.model.vo.ModelVO;
import com.airag.framework.config.ApiKeyResolver;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.infrastructure.entity.EvalCaseEntity;
import com.airag.infrastructure.entity.EvalCaseLabelEntity;
import com.airag.infrastructure.entity.EvalDatasetEntity;
import com.airag.infrastructure.entity.EvalResultEntity;
import com.airag.infrastructure.entity.EvalTaskEntity;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.QueryLogEntity;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.repository.EvalBaselineRepository;
import com.airag.infrastructure.repository.EvalCaseLabelRepository;
import com.airag.infrastructure.repository.EvalCaseRepository;
import com.airag.infrastructure.repository.EvalDatasetRepository;
import com.airag.infrastructure.repository.EvalGateRepository;
import com.airag.infrastructure.repository.EvalResultRepository;
import com.airag.infrastructure.repository.EvalTaskRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.QueryLogRepository;
import com.airag.infrastructure.entity.EvalBaselineEntity;
import com.airag.infrastructure.entity.EvalGateEntity;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 评测领域服务。
 *
 * <p>负责数据集 CRUD、用例管理、任务管理、回调处理等核心业务逻辑。</p>
 */
@Service
public class EvalDomainService {

    private static final Logger LOGGER = LoggerFactory.getLogger(EvalDomainService.class);

    private final EvalDatasetRepository evalDatasetRepository;
    private final EvalCaseRepository evalCaseRepository;
    private final EvalCaseLabelRepository evalCaseLabelRepository;
    private final EvalTaskRepository evalTaskRepository;
    private final EvalResultRepository evalResultRepository;
    private final QueryLogRepository queryLogRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final PythonServiceGateway pythonServiceGateway;
    private final EvalBaselineRepository evalBaselineRepository;
    private final EvalGateRepository evalGateRepository;
    private final EvalGateEvaluator evalGateEvaluator;
    private final ModelDomainService modelDomainService;
    private final KnowledgeBaseDomainService knowledgeBaseDomainService;
    private final ApiKeyResolver apiKeyResolver;

    public EvalDomainService(EvalDatasetRepository evalDatasetRepository,
                             EvalCaseRepository evalCaseRepository,
                             EvalCaseLabelRepository evalCaseLabelRepository,
                             EvalTaskRepository evalTaskRepository,
                             EvalResultRepository evalResultRepository,
                             QueryLogRepository queryLogRepository,
                             KnowledgeBaseRepository knowledgeBaseRepository,
                             PythonServiceGateway pythonServiceGateway,
                             EvalBaselineRepository evalBaselineRepository,
                             EvalGateRepository evalGateRepository,
                             EvalGateEvaluator evalGateEvaluator,
                             ModelDomainService modelDomainService,
                             KnowledgeBaseDomainService knowledgeBaseDomainService,
                             ApiKeyResolver apiKeyResolver) {
        this.evalDatasetRepository = evalDatasetRepository;
        this.evalCaseRepository = evalCaseRepository;
        this.evalCaseLabelRepository = evalCaseLabelRepository;
        this.evalTaskRepository = evalTaskRepository;
        this.evalResultRepository = evalResultRepository;
        this.queryLogRepository = queryLogRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.pythonServiceGateway = pythonServiceGateway;
        this.evalBaselineRepository = evalBaselineRepository;
        this.evalGateRepository = evalGateRepository;
        this.evalGateEvaluator = evalGateEvaluator;
        this.modelDomainService = modelDomainService;
        this.knowledgeBaseDomainService = knowledgeBaseDomainService;
        this.apiKeyResolver = apiKeyResolver;
    }

    // ==================== 数据集管理 ====================

    /**
     * 创建评测数据集。
     */
    public EvalDatasetVO createDataset(CreateDatasetCommand command, Long userId) {
        EvalDatasetEntity entity = new EvalDatasetEntity();
        entity.setDatasetName(command.getDatasetName());
        entity.setDescription(command.getDescription());
        entity.setKbId(command.getKbId());
        entity.setSourceType("manual");
        entity.setCaseCount(0);
        entity.setCreatedBy(userId);
        evalDatasetRepository.insert(entity);

        LOGGER.info("【评测】数据集已创建 | id={} | name={}", entity.getId(), entity.getDatasetName());
        return EvalConverter.toDatasetVO(entity);
    }

    /**
     * 一键导入官方基准集（gold-portable.json，124 条语义锚点用例）。
     *
     * <p>与 eval-kit 保持唯一真相源：gold 数据以 classpath 资源副本随服务打包，
     * 导入时把每条 case 的 expected/forbidden/scope 落成 anchorMode 用例，
     * 并把 anchors/documents/matching 全局数据存入 dataset.goldConfigJson，
     * 供 Python 评测执行时构造统一 hit（doc 逻辑键 + text）用。</p>
     */
    public EvalDatasetVO importGoldDataset(ImportGoldCommand command, Long userId) {
        String goldJson;
        try (java.io.InputStream in = Thread.currentThread().getContextClassLoader()
                .getResourceAsStream("eval/gold/gold-portable.json")) {
            if (in == null) {
                throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "官方基准集资源不存在（eval/gold/gold-portable.json）");
            }
            goldJson = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new BizException(ErrorCodes.SYSTEM_ERROR, "读取官方基准集失败：" + e.getMessage());
        }

        cn.hutool.json.JSONObject gold = JSONUtil.parseObj(goldJson);
        cn.hutool.json.JSONArray cases = gold.getJSONArray("cases");
        if (cases == null || cases.isEmpty()) {
            throw new BizException(ErrorCodes.SYSTEM_ERROR, "官方基准集无用例数据");
        }

        // 全局配置：anchors / documents / matching 随 payload 传 Python
        java.util.Map<String, Object> goldConfig = new LinkedHashMap<>();
        goldConfig.put("version", gold.get("version"));
        goldConfig.put("matching", gold.get("matching"));
        goldConfig.put("documents", gold.get("documents"));
        goldConfig.put("anchors", gold.get("anchors"));
        String goldConfigJson = JSONUtil.toJsonStr(goldConfig);

        EvalDatasetEntity dataset = new EvalDatasetEntity();
        dataset.setDatasetName(command.getDatasetName());
        dataset.setDescription(command.getDescription());
        dataset.setKbId(command.getKbId());
        dataset.setSourceType("gold");
        dataset.setGoldSource("gold-portable.json");
        dataset.setEvalMode("anchor");
        dataset.setGoldConfigJson(goldConfigJson);
        dataset.setCaseCount(cases.size());
        dataset.setCreatedBy(userId);
        evalDatasetRepository.insert(dataset);

        java.util.List<EvalCaseEntity> caseEntities = new ArrayList<>();
        int order = 1;
        for (Object item : cases) {
            cn.hutool.json.JSONObject c = (cn.hutool.json.JSONObject) item;
            EvalCaseEntity caseEntity = new EvalCaseEntity();
            caseEntity.setDatasetId(dataset.getId());
            caseEntity.setQuestion(c.getStr("q"));
            caseEntity.setEvalMode("anchor");
            caseEntity.setCaseKey(c.getStr("id"));
            cn.hutool.json.JSONObject anchor = new cn.hutool.json.JSONObject();
            anchor.set("expected", c.get("expected"));
            anchor.set("forbidden", c.get("forbidden"));
            anchor.set("scope", c.get("scope"));
            anchor.set("cat", c.get("cat"));
            caseEntity.setAnchorJson(JSONUtil.toJsonStr(anchor));
            caseEntity.setDifficulty("medium");
            caseEntity.setSortOrder(order++);
            caseEntities.add(caseEntity);
        }
        evalCaseRepository.batchInsert(caseEntities);

        LOGGER.info("【评测】官方基准集导入完成 | datasetId={} | cases={} | anchors={}",
                dataset.getId(), caseEntities.size(),
                gold.getJSONObject("anchors") == null ? 0 : gold.getJSONObject("anchors").size());
        return EvalConverter.toDatasetVO(dataset);
    }

    /**
     * 删除数据集（级联删除用例、标签、关联任务和结果）。
     */
    public void deleteDataset(Long datasetId) {
        EvalDatasetEntity dataset = evalDatasetRepository.findById(datasetId);
        if (dataset == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "数据集不存在");
        }

        // 级联删除关联的任务和结果
        List<EvalTaskEntity> tasks = evalTaskRepository.findByDatasetId(datasetId);
        for (EvalTaskEntity task : tasks) {
            evalResultRepository.deleteByTaskId(task.getId());
        }
        // 通过 mapper 删除任务（Repository 暂未提供 deleteByDatasetId）
        for (EvalTaskEntity task : tasks) {
            evalTaskRepository.updateStatus(task.getTaskCode(), "cancelled", null, null, "数据集已删除");
        }

        // 删除所有用例的标签，再删除用例
        List<EvalCaseEntity> cases = evalCaseRepository.findByDatasetId(datasetId);
        for (EvalCaseEntity c : cases) {
            evalCaseLabelRepository.deleteByCaseId(c.getId());
        }
        evalCaseRepository.deleteByDatasetId(datasetId);
        evalDatasetRepository.deleteById(datasetId);

        LOGGER.info("【评测】数据集已删除 | id={} | name={}", datasetId, dataset.getDatasetName());
    }

    /**
     * 获取数据集详情。
     */
    public EvalDatasetVO getDatasetDetail(Long datasetId) {
        EvalDatasetEntity entity = evalDatasetRepository.findById(datasetId);
        if (entity == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "数据集不存在");
        }
        EvalDatasetVO vo = EvalConverter.toDatasetVO(entity);
        // 填充知识库名称
        if (entity.getKbId() != null) {
            KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(entity.getKbId());
            if (kb != null) {
                vo.setKbName(kb.getKbName());
            }
        }
        return vo;
    }

    /**
     * 分页列出数据集。
     */
    public PageVO<EvalDatasetVO> listDatasets(int pageNo, int pageSize) {
        Page<EvalDatasetEntity> page = evalDatasetRepository.selectPage(pageNo, pageSize);
        Map<Long, String> kbNameMap = buildKbNameMap(page.getRecords());
        List<EvalDatasetVO> list = page.getRecords().stream().map(entity -> {
            EvalDatasetVO vo = EvalConverter.toDatasetVO(entity);
            if (entity.getKbId() != null) {
                vo.setKbName(kbNameMap.get(entity.getKbId()));
            }
            return vo;
        }).collect(Collectors.toList());
        return PageVO.of(pageNo, pageSize, page.getTotal(), list);
    }

    // ==================== 用例管理 ====================

    /**
     * 从查询日志批量导入用例。
     *
     * @deprecated P0-2 起日志导入改为「发现候选」：走 {@code EvalCandidateUseCase.discoverFromLogs()}，
     *             只写候选池、不直写 expected，避免自我标注。此方法保留仅为兼容旧调用，
     *             新路径不得再调用（它把 topResultIds 当标答，指标会虚高）。
     */
    @Deprecated
    public int importCasesFromLogs(ImportFromLogsCommand command) {
        Long datasetId = command.getDatasetId();
        EvalDatasetEntity dataset = evalDatasetRepository.findById(datasetId);
        if (dataset == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "数据集不存在");
        }

        // 从 log_query 表查询已有的分页日志
        // QueryLogRepository 只有 save 和 findByTraceId，需要用 mapper 直接查
        // 这里使用 QueryLogMapper 的 selectList 方法
        int maxCases = command.getMaxCases() != null ? command.getMaxCases() : 100;
        int minResultCount = command.getMinResultCount() != null ? command.getMinResultCount() : 1;

        // 查询所有日志条目（简单实现：取最近 500 条，由条件过滤）
        List<QueryLogEntity> logs = queryLogRepository.findAllForEval(
            command.getKbId(), command.getQueryType(),
            command.getDateStart(), command.getDateEnd(),
            maxCases, minResultCount);

        int imported = 0;
        for (QueryLogEntity log : logs) {
            if (imported >= maxCases) {
                break;
            }
            if (log.getQueryText() == null || log.getQueryText().isBlank()) {
                continue;
            }

            EvalCaseEntity caseEntity = new EvalCaseEntity();
            caseEntity.setDatasetId(datasetId);
            caseEntity.setQuestion(log.getQueryText());
            caseEntity.setExpectedDocIds(log.getTopResultIds());
            caseEntity.setExpectedChunkIds(log.getTopChunkIds());
            caseEntity.setSourceQueryLogId(log.getId());
            caseEntity.setSortOrder(imported + 1);
            evalCaseRepository.insert(caseEntity);
            imported++;
        }

        // 更新用例计数
        evalDatasetRepository.incrementCaseCount(datasetId, imported);
        dataset.setSourceType("imported");
        evalDatasetRepository.updateById(dataset);

        LOGGER.info("【评测】从查询日志导入用例完成 | datasetId={} | imported={}", datasetId, imported);
        return imported;
    }

    /**
     * 添加单个用例。
     */
    public EvalCaseVO addCase(Long datasetId, AddCaseCommand command) {
        EvalDatasetEntity dataset = evalDatasetRepository.findById(datasetId);
        if (dataset == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "数据集不存在");
        }

        EvalCaseEntity entity = new EvalCaseEntity();
        entity.setDatasetId(datasetId);
        entity.setQuestion(command.getQuestion());
        entity.setExpectedAnswer(command.getExpectedAnswer());
        entity.setExpectedDocIds(command.getExpectedDocIds());
        entity.setExpectedChunkIds(command.getExpectedChunkIds());
        entity.setEvalMode(command.getEvalMode() == null || command.getEvalMode().isBlank()
                ? "id" : command.getEvalMode());
        entity.setAnchorJson(command.getAnchorJson());
        entity.setDifficulty(command.getDifficulty());

        // 计算排序号
        long count = evalCaseRepository.countByDatasetId(datasetId);
        entity.setSortOrder((int) count + 1);

        evalCaseRepository.insert(entity);

        // 如果有标签信息，创建标签
        List<EvalCaseLabelEntity> labels = new ArrayList<>();
        if (command.getLabelName() != null && !command.getLabelName().isBlank()) {
            EvalCaseLabelEntity label = new EvalCaseLabelEntity();
            label.setCaseId(entity.getId());
            label.setLabelName(command.getLabelName());
            label.setLabelValue(command.getLabelValue());
            evalCaseLabelRepository.insert(label);
            labels.add(label);
        }

        evalDatasetRepository.incrementCaseCount(datasetId, 1);

        LOGGER.info("【评测】用例已添加 | datasetId={} | caseId={} | question={}", datasetId, entity.getId(), command.getQuestion());
        return EvalConverter.toCaseVO(entity, labels);
    }

    /**
     * 获取数据集的用例列表。
     */
    public List<EvalCaseVO> listCases(Long datasetId) {
        List<EvalCaseEntity> cases = evalCaseRepository.findByDatasetId(datasetId);
        return cases.stream().map(c -> {
            List<EvalCaseLabelEntity> labels = evalCaseLabelRepository.findByCaseId(c.getId());
            return EvalConverter.toCaseVO(c, labels);
        }).collect(Collectors.toList());
    }

    /**
     * 为用例添加标签。
     */
    public void addLabel(Long caseId, String labelName, String labelValue) {
        EvalCaseEntity caseEntity = evalCaseRepository.findById(caseId);
        if (caseEntity == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "用例不存在");
        }
        EvalCaseLabelEntity label = new EvalCaseLabelEntity();
        label.setCaseId(caseId);
        label.setLabelName(labelName);
        label.setLabelValue(labelValue);
        evalCaseLabelRepository.insert(label);
    }

    // ==================== 任务管理 ====================

    /**
     * 创建评测任务，并触发 Python 异步执行。
     */
    public EvalTaskVO createTask(CreateTaskCommand command, Long userId) {
        EvalDatasetEntity dataset = evalDatasetRepository.findById(command.getDatasetId());
        if (dataset == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "数据集不存在");
        }

        String taskCode = "EVAL-" + IdUtil.fastSimpleUUID().substring(0, 12).toUpperCase();
        // evalMode 优先取命令显式指定，否则继承数据集的 evalMode（gold 数据集为 anchor）
        String evalMode = command.getEvalMode() == null || command.getEvalMode().isBlank()
                ? ("anchor".equals(dataset.getEvalMode()) ? "anchor" : "retrieval_only")
                : command.getEvalMode();

        EvalTaskEntity entity = new EvalTaskEntity();
        entity.setTaskCode(taskCode);
        entity.setDatasetId(command.getDatasetId());
        entity.setKbId(command.getKbId());
        entity.setTaskStatus("running");
        entity.setEvalConfig(command.getEvalConfig());
        entity.setTotalCases(dataset.getCaseCount());
        entity.setCompletedCases(0);
        entity.setEvalMode(evalMode);
        entity.setSnapshotJson(buildSnapshot(command, dataset));
        entity.setProvenanceChecksum(DigestUtil.md5Hex(entity.getSnapshotJson()));
        entity.setStartedAt(LocalDateTime.now());
        entity.setCreatedBy(userId);
        evalTaskRepository.insert(entity);

        LOGGER.info("【评测】任务已创建 | taskCode={} | datasetId={} | evalMode={} | totalCases={}",
                taskCode, command.getDatasetId(), evalMode, dataset.getCaseCount());

        // 触发 Python 异步执行
        if (!triggerPythonExecution(taskCode, command, dataset)) {
            entity.setTaskStatus("failed");
            entity.setFinishedAt(LocalDateTime.now());
            entity.setErrorMessage("触发 Python 评测执行失败");
        }

        return EvalConverter.toTaskVO(entity);
    }

    /**
     * 构建任务创建时的不可变快照（dataset/case 内容、KB、检索配置、eval mode）。
     */
    private String buildSnapshot(CreateTaskCommand command, EvalDatasetEntity dataset) {
        List<EvalCaseEntity> cases = evalCaseRepository.findByDatasetId(dataset.getId());
        List<Map<String, Object>> caseSnapshots = new ArrayList<>();
        for (EvalCaseEntity c : cases) {
            Map<String, Object> caseMap = new LinkedHashMap<>();
            caseMap.put("caseId", c.getId());
            caseMap.put("question", c.getQuestion());
            caseMap.put("expectedDocIds", c.getExpectedDocIds());
            caseMap.put("expectedChunkIds", c.getExpectedChunkIds());
            caseMap.put("evalMode", c.getEvalMode());
            caseMap.put("anchorJson", c.getAnchorJson());
            caseMap.put("caseKey", c.getCaseKey());
            caseMap.put("expectedAnswer", c.getExpectedAnswer());
            caseSnapshots.add(caseMap);
        }
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("schemaVersion", "v1.1");
        snapshot.put("dataset", dataset.getDatasetName());
        snapshot.put("datasetSourceType", dataset.getSourceType());
        snapshot.put("datasetEvalMode", dataset.getEvalMode());
        snapshot.put("goldSource", dataset.getGoldSource());
        snapshot.put("kbId", command.getKbId() != null ? command.getKbId() : dataset.getKbId());
        snapshot.put("evalMode", command.getEvalMode() == null ? "retrieval_only" : command.getEvalMode());
        snapshot.put("evalConfig", command.getEvalConfig());
        snapshot.put("cases", caseSnapshots);
        return JSONUtil.toJsonStr(snapshot);
    }

    /**
     * 触发 Python 执行评测任务（fire-and-forget）。
     */
    private boolean triggerPythonExecution(String taskCode, CreateTaskCommand command, EvalDatasetEntity dataset) {
        try {
            List<EvalCaseEntity> cases = evalCaseRepository.findByDatasetId(dataset.getId());
            List<Map<String, Object>> caseMaps = new ArrayList<>();
            for (EvalCaseEntity c : cases) {
                Map<String, Object> caseMap = new LinkedHashMap<>();
                caseMap.put("case_id", c.getId());
                caseMap.put("question", c.getQuestion());
                caseMap.put("expected_doc_ids", c.getExpectedDocIds());
                caseMap.put("expected_chunk_ids", c.getExpectedChunkIds());
                caseMap.put("expected_answer", c.getExpectedAnswer());
                caseMap.put("eval_mode", c.getEvalMode());
                caseMap.put("anchor_json", c.getAnchorJson());
                caseMap.put("case_key", c.getCaseKey());
                caseMaps.add(caseMap);
            }

            // 把 eval_mode 和 gold_config 合并进 eval_config，供 Python 执行层按模式分流
            cn.hutool.json.JSONObject evalConfigObj = command.getEvalConfig() == null || command.getEvalConfig().isBlank()
                    ? new cn.hutool.json.JSONObject()
                    : JSONUtil.parseObj(command.getEvalConfig());
            // gold 数据集强制 anchor（保持既有行为）；否则尊重调用方显式指定的 answer 模式，
            // 其余回退 id。answer 模式在 Python 侧检索后生成答案并做判官评测。
            String requestedMode = command.getEvalMode() == null ? "" : command.getEvalMode().trim();
            String taskEvalMode;
            if ("anchor".equals(dataset.getEvalMode())) {
                taskEvalMode = "anchor";
            } else if ("answer".equals(requestedMode)) {
                taskEvalMode = "answer";
            } else {
                taskEvalMode = "id";
            }
            evalConfigObj.set("eval_mode", taskEvalMode);
            if ("anchor".equals(taskEvalMode) && dataset.getGoldConfigJson() != null) {
                evalConfigObj.set("gold_config", JSONUtil.parseObj(dataset.getGoldConfigJson()));
            }

            // answer 模式：把生成模型与判官模型配置随 eval_config 下发给 Python。
            // 生成模型沿用「KB 偏好 → 默认 LLM → ApiKeyResolver 解密」链路；
            // 判官模型由调用方在 eval_config.judge_model_code 指定，未指定则回退生成模型。
            // 这样评测用的模型与 Web「模型管理」(kb_model) 保持同源，避免此前 eval 通道
            // 只传 search_mode/top_k、导致 Python 一直拿 placeholder 模型的问题。
            if ("answer".equals(taskEvalMode)) {
                Long effectiveKbId = command.getKbId() != null ? command.getKbId() : dataset.getKbId();
                String judgeModelCode = evalConfigObj.getStr("judge_model_code");
                Map<String, Object> genParams = resolveLlmModelParams(effectiveKbId, null);
                Map<String, Object> judgeParams = resolveLlmModelParams(effectiveKbId, judgeModelCode);
                if (genParams != null && !genParams.isEmpty()) {
                    evalConfigObj.set("llm_model_params", genParams);
                }
                if (judgeParams != null && !judgeParams.isEmpty()) {
                    evalConfigObj.set("judge_model_params", judgeParams);
                }
            }

            pythonServiceGateway.evalExecute(
                taskCode,
                dataset.getId(),
                command.getKbId() != null ? command.getKbId() : dataset.getKbId(),
                evalConfigObj.toString(),
                caseMaps
            );
            return true;
        } catch (Exception e) {
            String errorMessage = buildTriggerFailureMessage(e);
            LocalDateTime finishedAt = LocalDateTime.now();
            LOGGER.error("【评测】触发 Python 执行失败 | taskCode={}", taskCode, e);
            evalTaskRepository.updateStatus(taskCode, "failed", null, finishedAt, errorMessage);
            return false;
        }
    }

    private String buildTriggerFailureMessage(Exception exception) {
        String detail = exception.getMessage();
        if (detail == null || detail.isBlank()) {
            detail = exception.getClass().getSimpleName();
        }
        detail = detail.replaceAll("[\\r\\n\\t]+", " ").trim();
        if (detail.length() > 400) {
            detail = detail.substring(0, 400);
        }
        return "触发 Python 评测执行失败: " + detail;
    }

    /**
     * 解析评测用 LLM 模型参数为可下发 Python 的 Map。
     *
     * <p>字段与 Python {@code LLMClient.generate} 的 knowledge_base_config 契约一致：
     * {@code llm_model / llm_api_url / llm_api_key / llm_max_tokens / llm_ext_config}。
     * 密钥在此解密后进程内下发（不落库、不回显前端）。</p>
     *
     * @param kbId      知识库 ID，读取该 KB 的 LLM 模型偏好；可为空
     * @param modelCode 指定模型编码（判官模型）；为空时按 KB 偏好 → 默认 LLM 解析
     * @return 模型参数 Map；解析不到模型返回 null（Python 侧回退 .env / 生成模型）
     */
    private Map<String, Object> resolveLlmModelParams(Long kbId, String modelCode) {
        try {
            ModelVO model = null;
            boolean explicit = modelCode != null && !modelCode.isBlank();
            if (explicit) {
                final String code = modelCode.trim();
                model = modelDomainService.listByType("llm").stream()
                        .filter(candidate -> code.equals(candidate.getModelCode()))
                        .findFirst().orElse(null);
            }
            if (model == null && !explicit && kbId != null) {
                // 仅生成模型走 KB 偏好；判官显式指定时不让 KB 偏好覆盖
                try {
                    KbConfigVO config = knowledgeBaseDomainService.getConfig(kbId);
                    if (config != null && config.getLlmModel() != null && !config.getLlmModel().isBlank()) {
                        final String kbModelCode = config.getLlmModel().trim();
                        model = modelDomainService.listByType("llm").stream()
                                .filter(candidate -> kbModelCode.equals(candidate.getModelCode()))
                                .findFirst().orElse(null);
                    }
                } catch (Exception e) {
                    LOGGER.debug("【评测】读取 KB 模型偏好失败，回退默认 LLM | kbId={}", kbId, e);
                }
            }
            if (model == null) {
                model = modelDomainService.getDefaultByType("llm");
            }
            if (model == null) {
                LOGGER.warn("【评测】未解析到 LLM 模型，评测将回退 Python 默认配置 | kbId={} | modelCode={}",
                        kbId, modelCode);
                return null;
            }

            Map<String, Object> params = new LinkedHashMap<>();
            params.put("llm_model", model.getModelCode());
            if (model.getApiUrl() != null && !model.getApiUrl().isBlank()) {
                params.put("llm_api_url", model.getApiUrl());
            }
            String apiKey = apiKeyResolver.resolve(model.getApiKeyRef());
            if (apiKey != null && !apiKey.isBlank()) {
                params.put("llm_api_key", apiKey);
            }
            if (model.getMaxTokens() != null) {
                params.put("llm_max_tokens", model.getMaxTokens());
            }
            if (model.getExtConfig() != null && !model.getExtConfig().isBlank()) {
                try {
                    params.put("llm_ext_config", JSONUtil.parseObj(model.getExtConfig()));
                } catch (Exception e) {
                    LOGGER.debug("【评测】模型 ext_config 解析失败，忽略 | modelCode={}", model.getModelCode(), e);
                }
            }
            return params;
        } catch (Exception e) {
            LOGGER.warn("【评测】解析 LLM 模型配置失败，回退 Python 默认配置 | kbId={} | modelCode={}",
                    kbId, modelCode, e);
            return null;
        }
    }

    /**
     * 处理 Python 回调（评测完成）。
     */
    public void handleCallback(EvalTaskCallbackCommand command) {
        EvalTaskEntity task = evalTaskRepository.findByTaskCode(command.getTaskCode());
        if (task == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "评测任务不存在: " + command.getTaskCode());
        }

        // 更新任务状态
        LocalDateTime now = LocalDateTime.now();
        boolean terminal = "completed".equals(command.getTaskStatus())
                || "failed".equals(command.getTaskStatus())
                || "cancelled".equals(command.getTaskStatus());
        evalTaskRepository.updateStatus(command.getTaskCode(), command.getTaskStatus(),
            task.getStartedAt(), terminal ? now : null,
            command.getErrorMessage());

        // 更新指标汇总
        if (command.getMetricSummary() != null) {
            evalTaskRepository.updateMetricSummary(command.getTaskCode(), command.getMetricSummary());
        }

        // 评测完成时评估质量门禁（report-only，不阻断任务终态）
        if (terminal && "completed".equals(command.getTaskStatus())) {
            evaluateGate(task, command.getMetricSummary());
        }

        // 更新完成用例数
        if (command.getCompletedCases() != null) {
            EvalTaskEntity updated = evalTaskRepository.findByTaskCode(command.getTaskCode());
            if (updated != null) {
                updated.setCompletedCases(command.getCompletedCases());
                evalTaskRepository.updateById(updated);
            }
        }

        // 删除旧结果，批量写入新结果
        if (command.getCaseResults() != null && !command.getCaseResults().isEmpty()) {
            evalResultRepository.deleteByTaskId(task.getId());

            for (EvalTaskCallbackCommand.EvalCaseResultDto caseResult : command.getCaseResults()) {
                EvalResultEntity result = new EvalResultEntity();
                result.setTaskId(task.getId());
                result.setCaseId(caseResult.getCaseId());
                result.setRank(caseResult.getRank());
                result.setScore(caseResult.getScore());
                result.setRecallAtK(caseResult.getRecallAtK());
                result.setMrr(caseResult.getMrr());
                result.setNdcgAtK(caseResult.getNdcgAtK());
                result.setRecalledDocIds(caseResult.getRecalledDocIds());
                result.setRecalledChunkIds(caseResult.getRecalledChunkIds());
                result.setLatencyMs(caseResult.getLatencyMs());
                result.setErrorMessage(caseResult.getErrorMessage());
                result.setAnswerText(caseResult.getAnswerText());
                result.setCitations(caseResult.getCitations());
                result.setTokenCount(caseResult.getTokenCount());
                result.setCost(caseResult.getCost());
                result.setFailureType(caseResult.getFailureType());
                result.setAnswerMetricsJson(caseResult.getAnswerMetricsJson());
                evalResultRepository.insert(result);
            }
        }

        LOGGER.info("【评测】任务回调处理完成 | taskCode={} | status={} | completedCases={}",
            command.getTaskCode(), command.getTaskStatus(), command.getCompletedCases());
    }

    /**
     * 取消评测任务。
     */
    public void cancelTask(Long taskId) {
        EvalTaskEntity task = evalTaskRepository.findById(taskId);
        if (task == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "评测任务不存在");
        }
        if (!"pending".equals(task.getTaskStatus()) && !"running".equals(task.getTaskStatus())) {
            throw new BizException(ErrorCodes.UNPROCESSABLE, "仅 pending 或 running 状态的任务可取消");
        }

        evalTaskRepository.updateStatus(task.getTaskCode(), "cancelled", null, LocalDateTime.now(), "用户手动取消");
        LOGGER.info("【评测】任务已取消 | taskCode={}", task.getTaskCode());
    }

    /**
     * 获取任务详情。
     */
    public EvalTaskVO getTaskDetail(Long taskId) {
        EvalTaskEntity entity = evalTaskRepository.findById(taskId);
        if (entity == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "评测任务不存在");
        }
        EvalTaskVO vo = EvalConverter.toTaskVO(entity);
        // 填充数据集名称
        EvalDatasetEntity dataset = evalDatasetRepository.findById(entity.getDatasetId());
        if (dataset != null) {
            vo.setDatasetName(dataset.getDatasetName());
        }
        return vo;
    }

    /**
     * 分页列出任务。
     */
    public PageVO<EvalTaskVO> listTasks(int pageNo, int pageSize) {
        Page<EvalTaskEntity> page = evalTaskRepository.selectPage(pageNo, pageSize);
        List<EvalTaskVO> list = page.getRecords().stream().map(entity -> {
            EvalTaskVO vo = EvalConverter.toTaskVO(entity);
            EvalDatasetEntity dataset = evalDatasetRepository.findById(entity.getDatasetId());
            if (dataset != null) {
                vo.setDatasetName(dataset.getDatasetName());
            }
            return vo;
        }).collect(Collectors.toList());
        return PageVO.of(pageNo, pageSize, page.getTotal(), list);
    }

    /**
     * 获取任务的评测结果列表（标准分页）。
     */
    public PageVO<EvalResultVO> getTaskResults(Long taskId, int pageNo, int pageSize) {
        EvalTaskEntity task = evalTaskRepository.findById(taskId);
        if (task == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "评测任务不存在");
        }
        List<EvalResultEntity> all = evalResultRepository.findByTaskId(taskId);
        // 内存分页（评测结果规模有限），避免新增 mapper 方法。
        int total = all.size();
        int from = Math.min((pageNo - 1) * pageSize, total);
        int to = Math.min(from + pageSize, total);
        List<EvalResultEntity> results = all.subList(from, to);
        // 批量查询 caseId → question 映射
        Map<Long, String> questionMap = new HashMap<>();
        for (EvalResultEntity r : results) {
            if (r.getCaseId() != null && !questionMap.containsKey(r.getCaseId())) {
                EvalCaseEntity caseEntity = evalCaseRepository.findById(r.getCaseId());
                if (caseEntity != null) {
                    questionMap.put(r.getCaseId(), caseEntity.getQuestion());
                }
            }
        }
        List<EvalResultVO> list = results.stream().map(entity -> {
            EvalResultVO vo = EvalConverter.toResultVO(entity);
            if (entity.getCaseId() != null) {
                vo.setQuestion(questionMap.get(entity.getCaseId()));
            }
            return vo;
        }).collect(Collectors.toList());
        return PageVO.of(pageNo, pageSize, (long) total, list);
    }

    // ==================== 内部工具方法 ====================

    /**
     * 授权用户显式 promote 一个已完成的评测任务为基线（不可变快照）。
     */
    public EvalBaselineEntity promoteBaseline(Long taskId, String configScope, Long userId) {
        EvalTaskEntity task = evalTaskRepository.findById(taskId);
        if (task == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "评测任务不存在");
        }
        if (!"completed".equals(task.getTaskStatus())) {
            throw new BizException(ErrorCodes.UNPROCESSABLE, "仅已完成的任务可设为基线");
        }
        EvalBaselineEntity baseline = new EvalBaselineEntity();
        baseline.setKbId(task.getKbId());
        baseline.setDatasetId(task.getDatasetId());
        baseline.setTaskId(taskId);
        baseline.setConfigScope(configScope == null || configScope.isBlank() ? "default" : configScope);
        baseline.setPromotedBy(userId);
        baseline.setPromotedAt(LocalDateTime.now());
        evalBaselineRepository.upsert(baseline);
        LOGGER.info("【评测】基线已 promote | taskId={} | kbId={} | datasetId={}", taskId, task.getKbId(), task.getDatasetId());
        return baseline;
    }

    /**
     * 比较当前任务与基线（report-only）。
     */
    public Map<String, Object> compareToBaseline(Long taskId, String configScope) {
        EvalTaskEntity task = evalTaskRepository.findById(taskId);
        if (task == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "评测任务不存在");
        }
        EvalBaselineEntity baseline = evalBaselineRepository.findByScope(
                task.getKbId(), task.getDatasetId(), configScope == null || configScope.isBlank() ? "default" : configScope);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("taskId", taskId);
        report.put("baselineTaskId", baseline != null ? baseline.getTaskId() : null);
        report.put("comparable", baseline != null);
        report.put("reportOnly", true);
        if (baseline == null) {
            report.put("verdict", "not-comparable");
            report.put("reason", "无对应基线");
            return report;
        }
        // 仅输出报告，不阻断：具体 metric delta 由前端/调用方从两者 metricSummary 计算
        report.put("verdict", "report");
        report.put("currentMetricSummary", task.getMetricSummary());
        report.put("baselineTaskId", baseline.getTaskId());
        return report;
    }

    /**
     * 配置/更新知识库评测质量门禁（默认 report-only）。
     */
    public EvalGateEntity configureGate(Long kbId, String policyJson, boolean reportOnly, Long userId) {
        EvalGateEntity gate = new EvalGateEntity();
        gate.setKbId(kbId);
        gate.setPolicyJson(policyJson);
        gate.setReportOnly(reportOnly);
        gate.setCreatedBy(userId);
        gate.setCreatedAt(LocalDateTime.now());
        gate.setUpdatedAt(LocalDateTime.now());
        evalGateRepository.upsert(gate);
        LOGGER.info("【门禁】已配置知识库门禁 | kbId={} | reportOnly={}", kbId, reportOnly);
        return evalGateRepository.findByKbId(kbId);
    }

    /**
     * 查询知识库评测质量门禁。
     */
    public EvalGateEntity getGate(Long kbId) {
        return evalGateRepository.findByKbId(kbId);
    }

    /**
     * 评估质量门禁并落库。
     *
     * <p><b>report-only 的唯一来源是 {@code kb_eval_gate.report_only} 列</b>，
     * 不再从 {@code policy_json} 里读 {@code reportOnly}。此前存在「列写了但没人读、
     * 评估器又从 JSON 里读同名键」的两处来源，运维改列不生效、改 JSON 又不知道要改，
     * 是实际踩过的坑。现在以列为准，policy_json 里的 reportOnly 视为无效键。</p>
     *
     * <p>阻断语义只在 verdict 上体现（pass / report_only / fail）。评测任务本身的
     * 终态不受影响——门禁失败不能把「评测跑完了」这件事抹掉，否则连失败原因都看不到。</p>
     */
    private void evaluateGate(EvalTaskEntity task, String metricSummary) {
        try {
            EvalGateEntity gate = evalGateRepository.findByKbId(task.getKbId());
            if (gate == null || gate.getPolicyJson() == null || gate.getPolicyJson().isBlank()) {
                evalTaskRepository.updateGateResult(task.getTaskCode(), "none", null);
                return;
            }
            // 相对退化阈值需要基线指标；无基线时退化检查跳过
            String baselineJson = null;
            EvalBaselineEntity baseline = evalBaselineRepository.findByScope(task.getKbId(), task.getDatasetId(), "default");
            if (baseline != null) {
                EvalTaskEntity baselineTask = evalTaskRepository.findById(baseline.getTaskId());
                if (baselineTask != null) {
                    baselineJson = baselineTask.getMetricSummary();
                }
            }
            // null 视为 report-only（安全默认值）：历史数据可能没写这一列
            boolean reportOnly = !Boolean.FALSE.equals(gate.getReportOnly());
            Map<String, Object> report = evalGateEvaluator.evaluate(
                    metricSummary, gate.getPolicyJson(), baselineJson, reportOnly);
            String verdict = String.valueOf(report.get("verdict"));
            evalTaskRepository.updateGateResult(task.getTaskCode(), verdict, JSONUtil.toJsonStr(report));
            LOGGER.info("【门禁】评测门禁评估完成 | taskCode={} | verdict={} | reportOnly={} | violations={}",
                    task.getTaskCode(), verdict, reportOnly, report.get("violationCount"));
        } catch (Exception e) {
            // 门禁失败绝不阻断评测主链路
            LOGGER.warn("【门禁】评估失败，忽略 | taskCode={}", task.getTaskCode(), e);
        }
    }

    /**
     * 查询某个评测任务的门禁判定结果（能力 6，供 CI 调用）。
     *
     * <p>返回结构刻意做成「CI 友好」：{@code blocking} 直接给出是否应当阻断，
     * 脚本不需要理解 verdict 的多值语义，也不需要用 jq 二次计算。</p>
     *
     * <p><b>任务未完成时 {@code blocking=false}</b>：CI 应当先等评测跑完。
     * 把「还没跑完」当成「阻断」会让 CI 在正常流程里误挂。</p>
     *
     * @param taskId 评测任务 ID
     * @return 判定结果，含 taskCode / taskStatus / gateStatus / blocking / violations / provenance
     */
    public Map<String, Object> getGateVerdict(Long taskId) {
        EvalTaskEntity task = evalTaskRepository.findById(taskId);
        if (task == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "评测任务不存在");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("taskId", task.getId());
        result.put("taskCode", task.getTaskCode());
        result.put("kbId", task.getKbId());
        result.put("datasetId", task.getDatasetId());
        result.put("taskStatus", task.getTaskStatus());
        // 评测结果可追溯到具体代码提交（方案验收标准 2）
        result.put("provenanceChecksum", task.getProvenanceChecksum());

        String gateStatus = task.getGateStatus();
        result.put("gateStatus", gateStatus);
        result.put("gateReport", task.getGateReportJson());

        boolean finished = "completed".equals(task.getTaskStatus()) || "failed".equals(task.getTaskStatus());
        boolean blocking = "fail".equals(gateStatus);
        result.put("blocking", blocking);
        if (!finished) {
            result.put("reason", "评测任务尚未结束，无法判定门禁");
        } else if (gateStatus == null || "none".equals(gateStatus)) {
            result.put("reason", "该知识库未配置门禁策略");
        } else {
            result.put("reason", blocking ? "门禁未通过，应阻断发布" : "门禁通过或仅报告，可继续");
        }
        return result;
    }

    /**
     * 批量构建 kbId → kbName 映射。
     */
    private Map<Long, String> buildKbNameMap(List<EvalDatasetEntity> datasets) {
        Map<Long, String> map = new HashMap<>();
        for (EvalDatasetEntity d : datasets) {
            if (d.getKbId() != null && !map.containsKey(d.getKbId())) {
                try {
                    KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(d.getKbId());
                    if (kb != null) {
                        map.put(d.getKbId(), kb.getKbName());
                    }
                } catch (Exception ignored) {
                    // ignore lookup failures
                }
            }
        }
        return map;
    }
}
