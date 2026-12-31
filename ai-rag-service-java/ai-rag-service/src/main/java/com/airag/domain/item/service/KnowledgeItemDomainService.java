package com.airag.domain.item.service;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.exception.HttpStatusBizException;
import com.airag.common.identity.DocumentKeys;
import com.airag.common.response.PageVO;
import com.airag.domain.enums.SourceType;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.domain.enums.TaskStatus;
import com.airag.domain.enums.TaskType;
import com.airag.domain.item.dto.CreateKnowledgeItemCommand;
import com.airag.domain.item.dto.TaskCallbackCommand;
import com.airag.domain.item.dto.UpdateKnowledgeItemCommand;
import com.airag.domain.item.vo.AsyncOperationResultVO;
import com.airag.domain.item.vo.AsyncTaskRefVO;
import com.airag.domain.item.vo.ChunkRevisionVO;
import com.airag.domain.item.vo.ItemVersionVO;
import com.airag.domain.item.vo.KnowledgeItemDetailVO;
import com.airag.domain.item.vo.NextActionVO;
import com.airag.domain.item.vo.ResourceStateVO;
import com.airag.domain.preset.PresetRegistry;
import com.airag.domain.review.ReviewStatus;
import com.airag.domain.review.ScanVerdict;
import com.airag.domain.review.TeamReviewPolicyService;
import com.airag.domain.review.DocumentPreScanService;
import com.airag.infrastructure.entity.ItemScanReportEntity;
import com.airag.infrastructure.repository.ItemScanReportRepository;
import com.airag.domain.task.service.TaskConverter;
import com.airag.domain.task.vo.TaskDetailVO;
import com.airag.framework.config.ApiKeyResolver;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.domain.item.port.ObjectStorage;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.domain.permission.service.AclVersionService;
import com.airag.domain.quota.QuotaCheckResult;
import com.airag.domain.quota.QuotaService;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.ReviewAuditRepository;
import com.airag.infrastructure.repository.IndexOutboxEventRepository;
import com.airag.infrastructure.entity.ReviewAuditEntity;
import com.airag.infrastructure.repository.ModelRepository;
import com.airag.infrastructure.repository.TaskRepository;
import com.airag.domain.faq.vo.ItemChunkVO;
import com.airag.infrastructure.entity.FileAssetEntity;
import com.airag.infrastructure.entity.ChunkRevisionEntity;
import com.airag.infrastructure.entity.ItemChunkEntity;
import com.airag.infrastructure.entity.ItemVersionEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.ModelEntity;
import com.airag.domain.model.service.ModelRateLimitConfig;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * 知识对象领域服务。
 *
 * <p>设计依据：{@code RAG异步任务与状态机设计文档.md}、{@code RAG索引双写一致性与可靠性设计文档.md}</p>
 *
 * @author Copilot
 * @since 2026-06-23
 */
@Service
public class KnowledgeItemDomainService {

    private static final Logger LOGGER = LoggerFactory.getLogger(KnowledgeItemDomainService.class);

    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final KnowledgeItemRepository knowledgeItemRepository;
    private final TaskRepository taskRepository;
    private final IndexOutboxEventRepository outboxEventRepository;
    private final PythonServiceGateway pythonServiceGateway;
    private final ObjectStorage objectStorage;
    private final PresetRegistry presetRegistry;
    private final ApiKeyResolver apiKeyResolver;
    private final ModelRepository modelRepository;
    private final AclVersionService aclVersionService;
    private final QuotaService quotaService;
    private final TeamReviewPolicyService reviewPolicyService;
    private final ReviewAuditRepository reviewAuditRepository;

    /** 预审扫描相关依赖：可选注入，缺席时降级为 CLEAN，保持旧行为（便于渐进式上线与测试）。 */
    private DocumentPreScanService preScanService;
    private ItemScanReportRepository scanReportRepository;

    /** 当前操作人解析依赖：可选注入，缺席时回退 Sa-Token 登录态（兼容既有单测直接 new）。 */
    private com.airag.common.auth.CurrentIdentityProvider currentIdentityProvider;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCurrentIdentityProvider(com.airag.common.auth.CurrentIdentityProvider currentIdentityProvider) {
        this.currentIdentityProvider = currentIdentityProvider;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPreScanService(DocumentPreScanService preScanService) {
        this.preScanService = preScanService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setScanReportRepository(ItemScanReportRepository scanReportRepository) {
        this.scanReportRepository = scanReportRepository;
    }

    public KnowledgeItemDomainService(
        KnowledgeBaseRepository knowledgeBaseRepository,
        KnowledgeItemRepository knowledgeItemRepository,
        TaskRepository taskRepository,
        IndexOutboxEventRepository outboxEventRepository,
        PythonServiceGateway pythonServiceGateway,
        ObjectStorage objectStorage,
        PresetRegistry presetRegistry,
        ApiKeyResolver apiKeyResolver,
        ModelRepository modelRepository,
        AclVersionService aclVersionService,
        QuotaService quotaService,
        TeamReviewPolicyService reviewPolicyService,
        ReviewAuditRepository reviewAuditRepository
    ) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.knowledgeItemRepository = knowledgeItemRepository;
        this.taskRepository = taskRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.pythonServiceGateway = pythonServiceGateway;
        this.objectStorage = objectStorage;
        this.presetRegistry = presetRegistry;
        this.apiKeyResolver = apiKeyResolver;
        this.modelRepository = modelRepository;
        this.aclVersionService = aclVersionService;
        this.quotaService = quotaService;
        this.reviewPolicyService = reviewPolicyService;
        this.reviewAuditRepository = reviewAuditRepository;
    }

    /**
     * 上传前的配额校验（能力 2）。
     *
     * <p>软限命中时放行并按 warn 级日志记录；硬限命中时抛 429（请求过多/容量超限），
     * 并在 message 里带上当前用量与上限——方案验收标准 1 明确要求「不是泛化 500」。</p>
     *
     * @param command 创建命令
     */
    /** 打开上传流并执行动作，统一处理 close() 的 IOException。 */
    private static <T> T withUploadStream(java.util.function.Supplier<java.io.InputStream> supplier,
                                          java.util.function.Function<java.io.InputStream, T> action) {
        try (java.io.InputStream in = supplier.get()) {
            return action.apply(in);
        } catch (java.io.IOException e) {
            throw new BizException(ErrorCodes.SYSTEM_EXECUTION_ERROR, "Read upload file failed");
        }
    }

    /** 流式 MD5：8KB 缓冲逐块计算，内存占用与文件大小无关。 */
    private static String md5Hex(java.io.InputStream input) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                md.update(buffer, 0, read);
            }
            StringBuilder sb = new StringBuilder(32);
            for (byte b : md.digest()) {
                sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new BizException(ErrorCodes.SYSTEM_EXECUTION_ERROR, "Compute file hash failed");
        }
    }

    /** 上传文件大小（流式上传优先取 command.fileSize）。 */
    private static long uploadFileSize(byte[] bytes, long streamSize) {
        return bytes != null ? bytes.length : streamSize;
    }

    private void enforceQuota(CreateKnowledgeItemCommand command) {
        long fileBytes = uploadFileSize(command.getFileBytes(), command.getFileSize());
        Long teamId = null;
        try {
            com.airag.infrastructure.entity.KnowledgeBaseEntity kb =
                    knowledgeBaseRepository.findById(command.getKbId());
            teamId = kb == null ? null : kb.getTeamId();
        } catch (Exception e) {
            LOGGER.debug("【配额】取 teamId 失败，仅校验 KB 维度 | kbId={}", command.getKbId(), e);
        }
        QuotaCheckResult result = quotaService.checkUpload(command.getKbId(), teamId, fileBytes);
        if (result.isAllowed()) {
            if (result.hasViolations()) {
                LOGGER.info("【配额】软限命中但已放行 | kbId={} | {}", command.getKbId(), result.describe());
            }
            return;
        }
        LOGGER.warn("【配额】硬限命中，拒绝上传 | kbId={} | {}", command.getKbId(), result.describe());
        throw new BizException(ErrorCodes.TOO_MANY_REQUESTS, "配额超限：" + result.describe());
    }

    /**
     * 上传前置查重（方案乙：前端算 MD5 后调用，命中则不传文件）。
     *
     * <p>只按内容指纹查同 KB 内已存在条目，不写库、不烧 token。返回既有条目信息供前端提示；
     * 与上传入口的幂等检测共用同一个 {@code findByKbIdAndContentHash}，避免两套算法漂移。</p>
     *
     * @return 命中时 map{duplicate=true,itemId,docKey,title}；未命中 map{duplicate=false}
     */
    public java.util.Map<String, Object> checkDuplicateByHash(Long kbId, String md5Hex) {
        java.util.Map<String, Object> result = new java.util.LinkedHashMap<>();
        if (kbId == null || md5Hex == null || md5Hex.isBlank()) {
            result.put("duplicate", Boolean.FALSE);
            return result;
        }
        KnowledgeItemEntity existing = knowledgeItemRepository.findByKbIdAndContentHash(kbId, md5Hex);
        if (existing == null) {
            result.put("duplicate", Boolean.FALSE);
            return result;
        }
        result.put("duplicate", Boolean.TRUE);
        result.put("itemId", existing.getId());
        result.put("docKey", resolveDocKey(existing));
        result.put("title", existing.getTitle());
        LOGGER.info("【前置查重】命中重复，前端可跳过文件传输 | kbId={} | md5={} | itemId={}",
            kbId, md5Hex, existing.getId());
        return result;
    }

    /**
     * 创建文件上传类型的知识对象。
     *
     * @param command 创建命令
     * @return 异步操作结果
     */
    public AsyncOperationResultVO createUploadedItem(CreateKnowledgeItemCommand command) {
        if (!knowledgeBaseRepository.existsById(command.getKbId())) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge base does not exist");
        }

        // v1.37: 身份与内容版本彻底分离。
        //   - sourceRef = 服务端生成的 docKey，内容变了仍是同一份文档的旧身份（页面上传视为新文档）；
        //   - content_hash = 文件字节指纹，仅用于「同一 KB 内字节完全相同」的防重。
        // 旧实现拿 MD5 当 sourceRef，导致同一文件无法在其他 KB 上传，且同名/改名判断混乱。
        boolean streaming = command.getFileStreamSupplier() != null;
        String fileHash = streaming
            ? withUploadStream(command.getFileStreamSupplier(), KnowledgeItemDomainService::md5Hex)
            : DigestUtil.md5Hex(command.getFileBytes());
        String uploadSourceType = command.getSourceType() == null ? "upload" : command.getSourceType();
        KnowledgeItemEntity existingItem = knowledgeItemRepository.findByKbIdAndContentHash(
            command.getKbId(), fileHash);
        if (existingItem != null) {
            LOGGER.info("Upload idempotency: same content already in KB, hash={} itemId={}",
                fileHash, existingItem.getId());
            AsyncOperationResultVO idempotentResult = new AsyncOperationResultVO();
            idempotentResult.setRequestStatus("idempotent");
            idempotentResult.setOperation("item_create");
            idempotentResult.setResourceType("item");
            idempotentResult.setResourceId(existingItem.getId());
            idempotentResult.setDocKey(resolveDocKey(existingItem));
            ResourceStateVO state = new ResourceStateVO();
            state.setItemStatus(existingItem.getStatus());
            state.setParseStatus(existingItem.getParseStatus());
            state.setVectorStatus(existingItem.getVectorStatus());
            state.setIndexStatus(existingItem.getIndexStatus());
            state.setLatestVersion("v" + (existingItem.getCurrentVersion() != null ? existingItem.getCurrentVersion() : 1));
            state.setEffectiveVersion("v" + (existingItem.getEffectiveVersion() != null ? existingItem.getEffectiveVersion() : 1));
            idempotentResult.setResourceState(state);
            return idempotentResult;
        }

        // V2 预审扫描（零 token）：乱码/损坏硬卡拒绝；低质/版本问题标记 SUSPICIOUS 交判态。
        // 100% 重复由上方 contentHash 幂等检测处理（返回既有 item，不再入库、不重复烧 token）。
        ScanVerdict scanVerdict = ScanVerdict.CLEAN;
        DocumentPreScanService.ScanResult scanResult = null;
        if (preScanService != null) {
            // 流式大文件不做全文文本预审：二进制 PDF 转 UTF-8 既无意义又会放大内存，
            // 仅保留标题版本比对与后续 Python 侧内容安全检查。
            scanResult = preScanService.scan(command.getItemTitle(),
                streaming ? null : command.getFileBytes(), command.getKbId());
            scanVerdict = scanResult.verdict();
            if (scanVerdict.isBlocked()) {
                LOGGER.warn("【预审扫描】文档未通过预审，拒绝上传 | kbId={} | title={} | findings={}",
                    command.getKbId(), command.getItemTitle(), scanResult.findingsJson());
                throw new BizException(ErrorCodes.BAD_REQUEST,
                    "文档未通过上传预审：内容乱码或格式损坏，请检查后重新上传");
            }
        }

        // 0. 配额前置检查（能力 2）。必须在 putObject 之前：超限时若对象已落 MinIO，
        //    会产生无 DB 记录引用的孤儿文件，只能靠人工清理。
        enforceQuota(command);

        // 1. 上传文件到对象存储，获取 objectKey
        String objectKey = "raw/" + command.getKbId() + "/" + fileHash + "_" + command.getFileName();
        if (streaming) {
            withUploadStream(command.getFileStreamSupplier(), in -> {
                objectStorage.putObject(objectKey, in, command.getFileSize(), command.getContentType());
                return null;
            });
        } else {
            objectStorage.putObject(objectKey, command.getFileBytes(), command.getContentType());
        }

        // 2. 构造记录，先 save → save() 会填充 itemId / fileId
        // docKey 是页面上传的稳定身份；内容 hash 只做防重，绝不再当身份用。
        String docKey = DocumentKeys.generate(DocumentKeys.SCOPE_UPLOAD);
        Map<String, Object> record = new LinkedHashMap<String, Object>();
        record.put("kbId", command.getKbId());
        record.put("sourceRef", docKey);
        record.put("docKey", docKey);
        record.put("itemTitle", command.getItemTitle());
        record.put("knowledgeType", command.getKnowledgeType() == null ? "document" : command.getKnowledgeType());
        record.put("sourceType", command.getSourceType() == null ? "upload" : command.getSourceType());
        record.put("description", command.getDescription());
        record.put("fileName", command.getFileName());
        record.put("contentType", command.getContentType());
        record.put("objectKey", objectKey);
        record.put("fileHash", fileHash);
        record.put("fileSize", Long.valueOf(uploadFileSize(command.getFileBytes(), command.getFileSize())));
        record.put("parseMode", deriveParseMode(objectKey));
        record.put("itemStatus", "draft");
        record.put("parseStatus", "pending");
        record.put("vectorStatus", "pending");
        record.put("indexStatus", "pending");
        record.put("parentId", command.getParentId());
        // V2 可溯源：记录上传者身份，落 kb_item.created_by / owner_id
        Long uploaderId = resolveCurrentUserId();
        if (uploaderId != null) {
            record.put("createdBy", uploaderId);
        }
        // V2 归属：团队 ID 冗余落 kb_item.team_id，供待审列表与权限过滤直接命中索引
        Long ownerTeamId = resolveKbTeamId(command.getKbId());
        if (ownerTeamId != null) {
            record.put("teamId", ownerTeamId);
        }
        // V2 审批判态：按 (团队, 上传者角色, 预审扫描裁决) 决定初始态，不信任前端传参
        record.put("reviewStatus", resolveReviewStatus(command.getKbId(), scanVerdict));

        // 存储文档级预设模版到 kb_item.ext_attrs
        String presetTemplate = command.getPresetTemplate();
        if (presetTemplate != null && !presetTemplate.isBlank()) {
            cn.hutool.json.JSONObject itemExt = new cn.hutool.json.JSONObject();
            itemExt.set("presetTemplate", presetTemplate);
            record.put("extAttrs", itemExt.toString());
        }

        // v1.6: 合并衰减参数到 ext_attrs
        if (command.getDecayModel() != null || command.getDecayHalfLifeDays() != null
                || command.getInitialConfidence() != null || command.getStaleThreshold() != null) {
            cn.hutool.json.JSONObject itemExt;
            String existing = (String) record.get("extAttrs");
            if (existing != null && !existing.isBlank()) {
                itemExt = JSONUtil.parseObj(existing);
            } else {
                itemExt = new cn.hutool.json.JSONObject();
            }
            if (command.getDecayModel() != null) {
                itemExt.set("decayModel", command.getDecayModel());
            }
            if (command.getDecayHalfLifeDays() != null) {
                itemExt.set("decayHalfLifeDays", command.getDecayHalfLifeDays());
            }
            if (command.getInitialConfidence() != null) {
                itemExt.set("initialConfidence", command.getInitialConfidence());
            }
            if (command.getStaleThreshold() != null) {
                itemExt.set("staleThreshold", command.getStaleThreshold());
            }
            record.put("extAttrs", itemExt.toString());
        }

        // 身份字段同时落到 ext_attrs：即使历史数据 sourceRef 仍是 hash，
        // 也能从 ext_attrs 恢复 docKey 给前端/API 展示。
        cn.hutool.json.JSONObject identityExt;
        String currentExt = (String) record.get("extAttrs");
        identityExt = currentExt == null || currentExt.isBlank()
            ? JSONUtil.createObj() : JSONUtil.parseObj(currentExt);
        identityExt.set("docKey", docKey);
        identityExt.set("contentHash", fileHash);
        record.put("extAttrs", identityExt.toString());

        knowledgeItemRepository.save(record);

        Long itemId = (Long) record.get("itemId");
        Long fileId = (Long) record.get("fileId");

        // V2 落预审扫描报告（可溯源：谁上传、扫描结论、问题清单）
        if (scanReportRepository != null && scanResult != null) {
            try {
                ItemScanReportEntity report = new ItemScanReportEntity();
                report.setItemId(itemId);
                report.setKbId(command.getKbId());
                report.setVerdict(scanVerdict.getCode());
                report.setFindingsJson(scanResult.findingsJson());
                report.setScanVersion(scanResult.scanVersion());
                report.setConfirmedBy(uploaderId);
                report.setConfirmedAt(java.time.LocalDateTime.now());
                report.setConfirmAction("uploaded");
                scanReportRepository.upsert(report);
            } catch (Exception e) {
                LOGGER.warn("【预审扫描】报告落库失败，不阻断上传 | itemId={} | reason={}", itemId, e.getMessage());
            }
        }

        // V1.4 管理员豁免留痕：绕过审批是合法权力，但必须可追溯
        writeBypassAuditIfNeeded(itemId, command.getKbId(), (String) record.get("reviewStatus"));

        // 保存版本记录（v1.36：写入原文 hash 与运行时配置指纹，供后续识别配置变更）
        String v1Config = mergeRuntimeConfig(
            knowledgeBaseRepository.getConfigSnapshot(command.getKbId()),
            command.getPresetTemplate(), command.getPresetOverrides());
        knowledgeItemRepository.saveVersion(itemId, "v1", fileId, "初始上传", fileHash, v1Config);

        // V2 审批与入库解耦：需要人工/自动审批的条目只落 item，不建任务、不调 Python，
        // 避免未审内容在审批前就消耗 embedding token；审批通过后由 enqueueIngestForItem 触发入库。
        // 只有直接可检索的 published（含管理员豁免）才在上传时立即入库。
        String reviewStatus = (String) record.get("reviewStatus");
        boolean ingestNow = ReviewStatus.PUBLISHED.getCode().equals(reviewStatus);
        TaskEntity taskEntity = null;
        if (ingestNow) {
            // 去重检查：同一 item 已有 pending/processing 任务则不重复创建
            if (taskRepository.hasActiveTaskForItem(itemId)) {
                LOGGER.warn(
                    "Duplicate task prevention: item {} already has active task, skipping creation. "
                    + "Using existing active task for response.",
                    itemId
                );
                taskEntity = findByActiveItemId(itemId);
            } else {
                String taskCode = "TASK_ITEM_" + itemId + "_" + IdUtil.fastSimpleUUID().substring(0, 8).toUpperCase();
                String kbBaseConfig = knowledgeBaseRepository.getConfigSnapshot(command.getKbId());
                String mergedConfig = mergeRuntimeConfig(kbBaseConfig, command.getPresetTemplate(), command.getPresetOverrides());
                String payload = buildTaskPayload(command.getKbId(), itemId, fileId,
                    objectKey, deriveParseMode(objectKey), mergedConfig,
                    command.getKnowledgeType(), command.getSourceType(),
                    docKey, null, command.getItemTitle(), null);
                taskEntity = taskRepository.saveTask(
                    taskCode,
                    TaskType.PARSE,
                    TaskStatus.PENDING,
                    itemId,
                    fileId,
                    command.getSourceType() == null ? "upload" : command.getSourceType(),
                    payload
                );
                try {
                    outboxEventRepository.insertEvent("item_created", itemId, payload, taskCode);
                } catch (Exception e) {
                    LOGGER.warn("Failed to insert outbox event for item {}, will be retried by scheduler", itemId, e);
                }
                triggerPythonTask(taskEntity, objectKey, command);
            }
        } else {
            LOGGER.info("【审批前置】条目暂不入库，等待审批通过后触发 | itemId={} | reviewStatus={}", itemId, reviewStatus);
        }
        TaskDetailVO taskDetail = taskEntity == null ? null : TaskConverter.toDetail(taskEntity);

        // 4. 构造响应
        AsyncOperationResultVO result = new AsyncOperationResultVO();
        result.setRequestStatus("accepted");
        result.setOperation("item_create");
        result.setResourceType("item");
        result.setResourceId(itemId);
        result.setDocKey(docKey);
        if (taskDetail != null) {
            result.setTask(TaskConverter.toTaskRef(taskDetail));
        }

        ResourceStateVO resourceState = new ResourceStateVO();
        resourceState.setItemStatus("draft");
        resourceState.setParseStatus("pending");
        resourceState.setVectorStatus("pending");
        resourceState.setIndexStatus("pending");
        resourceState.setLatestVersion("v1");
        resourceState.setEffectiveVersion("v0");
        result.setResourceState(resourceState);

        NextActionVO nextAction = new NextActionVO();
        if (taskDetail != null) {
            nextAction.setAction("poll_task");
            nextAction.setTaskQueryUrl("/rag/tasks/" + taskDetail.getTaskId());
            nextAction.setSuggestPollIntervalMs(Integer.valueOf(2000));
        } else {
            // 待审批条目：没有入库任务，轮询条目状态等待审批结果
            nextAction.setAction("poll_review");
            nextAction.setSuggestPollIntervalMs(Integer.valueOf(5000));
        }
        nextAction.setResourceQueryUrl("/rag/items/" + itemId);
        result.setNextAction(nextAction);

        // 方案乙：扫描命中问题（SUSPICIOUS）时把问题清单随上传响应带回，前端弹确认卡；
        // 此时条目已落 in_review 但未建入库任务，未烧 token，等待用户 continue/cancel。
        if (scanResult != null) {
            result.setScanReport(buildScanReportVO(itemId, scanVerdict, scanResult.findingsJson()));
        }

        return result;
    }

    /** 把扫描报告的 findingsJson 解析为响应 VO（方案乙确认卡数据源）。 */
    @SuppressWarnings("unchecked")
    private com.airag.domain.item.vo.ScanReportVO buildScanReportVO(
            Long itemId, ScanVerdict verdict, String findingsJson) {
        com.airag.domain.item.vo.ScanReportVO vo = new com.airag.domain.item.vo.ScanReportVO();
        vo.setItemId(itemId);
        vo.setVerdict(verdict.getCode());
        vo.setNeedsConfirm(verdict.needsReview());
        vo.setConfirmAction("uploaded");
        try {
            if (findingsJson != null && !findingsJson.isBlank()) {
                java.util.List<java.util.Map<String, Object>> parsed = new java.util.ArrayList<>();
                for (Object node : JSONUtil.parseArray(findingsJson)) {
                    if (node instanceof java.util.Map<?, ?> map) {
                        java.util.Map<String, Object> entry = new java.util.LinkedHashMap<>();
                        for (java.util.Map.Entry<?, ?> e : map.entrySet()) {
                            entry.put(String.valueOf(e.getKey()), e.getValue());
                        }
                        parsed.add(entry);
                    }
                }
                vo.setFindings(parsed);
            } else {
                vo.setFindings(java.util.List.of());
            }
        } catch (RuntimeException e) {
            LOGGER.warn("【预审扫描】findingsJson 解析失败，返回空清单 | itemId={} | reason={}",
                itemId, e.getMessage());
            vo.setFindings(java.util.List.of());
        }
        return vo;
    }

    /**
     * 创建纯文本/AI推送类型的知识对象（不上传文件，content 直接写入 MinIO 作为 .md 文件交由解析管线）。
     *
     * @param command 创建命令（来自 API JSON body）
     * @return 异步操作结果
     */
    public AsyncOperationResultVO createTextItem(CreateKnowledgeItemCommand command) {
        if (!knowledgeBaseRepository.existsById(command.getKbId())) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge base does not exist");
        }

        // v1.37: 外部 ID（sourceRef / docKey）是身份；未带 ID 时服务端生成并回传。
        String effectiveSourceType = command.getSourceType() == null ? "api_push" : command.getSourceType();
        // 开放化：sourceType 直接使用字符串，不要求属于内置枚举（支持扩展连接器自定义类型）
        String srcType = effectiveSourceType;
        String sourceRef = DocumentKeys.normalize(command.getSourceRef());
        String docKey = sourceRef.isEmpty()
            ? DocumentKeys.generate(DocumentKeys.SCOPE_API_PUSH) : sourceRef;
        if (!sourceRef.isEmpty()) {
            KnowledgeItemEntity existing = knowledgeItemRepository.findByKbIdSourceTypeAndSourceRef(
                command.getKbId(), srcType, sourceRef);
            if (existing != null) {
                // v1.9: 外部更新场景 —— 对比 contentHash，内容变更则更新并触发重新索引
                byte[] contentBytes = command.getContent().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                String newHash = DigestUtil.md5Hex(contentBytes);
                String existingHash = existing.getContentHash() != null && !existing.getContentHash().isBlank()
                    ? existing.getContentHash() : extractContentHash(existing.getExtAttrs());

                if (newHash.equals(existingHash)) {
                    // 内容未变化，真正幂等
                    LOGGER.info("Sync idempotency: item already exists and content unchanged sourceType={} sourceRef={} itemId={}",
                        effectiveSourceType, sourceRef, existing.getId());
                    KnowledgeItemDetailVO detail = KnowledgeItemConverter.toDetail(existing, null);
                    AsyncOperationResultVO idempotentResult = new AsyncOperationResultVO();
                    idempotentResult.setRequestStatus("idempotent");
                    idempotentResult.setOperation("item_create");
                    idempotentResult.setResourceType("item");
                    idempotentResult.setResourceId(existing.getId());
                    idempotentResult.setDocKey(resolveDocKey(existing));
                    ResourceStateVO state = new ResourceStateVO();
                    state.setItemStatus(existing.getStatus());
                    state.setParseStatus(existing.getParseStatus());
                    state.setVectorStatus(existing.getVectorStatus());
                    state.setIndexStatus(existing.getIndexStatus());
                    state.setLatestVersion("v" + existing.getCurrentVersion());
                    state.setEffectiveVersion("v" + existing.getEffectiveVersion());
                    idempotentResult.setResourceState(state);
                    return idempotentResult;
                }

                // 内容已变更，更新现有 item 并触发重新索引
                LOGGER.info("Sync update: content changed for sourceType={} sourceRef={} itemId={}, triggering re-index",
                    effectiveSourceType, sourceRef, existing.getId());

                String fileName = command.getItemTitle() + ".md";
                String objectKey = "raw/" + existing.getKbId() + "/" + newHash + "_" + fileName;
                objectStorage.putObject(objectKey, contentBytes, "text/markdown");

                // 更新 ext_attrs 中的 objectKey 和 contentHash
                cn.hutool.json.JSONObject updatedAttrs;
                String existingExt = existing.getExtAttrs();
                if (existingExt != null && !existingExt.isBlank()) {
                    try {
                        updatedAttrs = JSONUtil.parseObj(existingExt);
                    } catch (Exception ignore) {
                        updatedAttrs = JSONUtil.createObj();
                    }
                } else {
                    updatedAttrs = JSONUtil.createObj();
                }
                updatedAttrs.set("objectKey", objectKey);
                updatedAttrs.set("docKey", resolveDocKey(existing));
                updatedAttrs.set("contentHash", newHash);
                // 合并传入的 extAttrs、tags、metadata
                if (command.getTags() != null) {
                    updatedAttrs.set("tags", command.getTags());
                }
                if (command.getMetadata() != null) {
                    updatedAttrs.set("metadata", command.getMetadata());
                }
                if (command.getPresetTemplate() != null && !command.getPresetTemplate().isBlank()) {
                    updatedAttrs.set("presetTemplate", command.getPresetTemplate());
                }

                int newVersion = existing.getCurrentVersion() + 1;
                int oldEffectiveVersion = existing.getEffectiveVersion() != null ? existing.getEffectiveVersion() : 1;
                String effectiveAt = normalizeEffectiveAt(command.getEffectiveAt());
                boolean scheduled = effectiveAt != null;
                if (scheduled && !canManageSchedule(existing, resolveCurrentUserId())) {
                    throw new BizException(ErrorCodes.FORBIDDEN,
                        "仅文档作者或管理员可设置版本定时生效");
                }
                knowledgeItemRepository.updateMeta(existing.getId(),
                    command.getItemTitle(), command.getDescription(),
                    existing.getVisibilityScope(), existing.getParentId(),
                    updatedAttrs.toString());
                // 更新版本号；内容指纹刷新但 docKey（sourceRef）保持不变。
                // 排期版本 currentVersion 前进、effectiveVersion 保持旧值。
                knowledgeItemRepository.updateVersion(existing.getId(), newVersion,
                    scheduled ? oldEffectiveVersion : newVersion);
                knowledgeItemRepository.updateContentHash(existing.getId(), newHash);
                // 内容已变更：递增内容版本使旧缓存失效；排期版本无可见变化，到点翻转再 bump。
                if (!scheduled) {
                    aclVersionService.bumpContent(existing.getKbId());
                }
                String configSnapshot = knowledgeBaseRepository.getConfigSnapshot(existing.getKbId());
                if (scheduled) {
                    knowledgeItemRepository.saveVersionScheduled(existing.getId(), "v" + newVersion, null,
                        "外部更新（排期 " + effectiveAt + " 生效）: sourceRef=" + sourceRef,
                        newHash, configSnapshot, effectiveAt, "scheduled");
                    LOGGER.info("【版本排期】API 推送新版本待生效 | itemId={} | version=v{} | effectiveAt={}",
                        existing.getId(), newVersion, effectiveAt);
                } else {
                    knowledgeItemRepository.saveVersion(existing.getId(), "v" + newVersion, null,
                        "外部更新: sourceRef=" + sourceRef, newHash, configSnapshot);
                }

                // 重置状态
                knowledgeItemRepository.updateStatuses(existing.getId(), "draft", "pending", "pending", "pending");

                // 创建异步解析任务
                String taskCode = "TASK_ITEM_" + existing.getId() + "_" + IdUtil.fastSimpleUUID().substring(0, 8).toUpperCase();
                String kbBaseConfig = knowledgeBaseRepository.getConfigSnapshot(existing.getKbId());
                String mergedConfig = mergeRuntimeConfig(kbBaseConfig, command.getPresetTemplate(), command.getPresetOverrides());
                String payload = buildTaskPayload(existing.getKbId(), existing.getId(), null,
                    objectKey, deriveParseMode(objectKey), mergedConfig,
                    existing.getKnowledgeType(), effectiveSourceType,
                    sourceRef, null, command.getItemTitle(), null, newVersion, effectiveAt);
                TaskEntity taskEntity = taskRepository.saveTask(
                    taskCode, TaskType.PARSE, TaskStatus.PENDING, existing.getId(), null,
                    effectiveSourceType, payload);

                try {
                    outboxEventRepository.insertEvent("item_updated", existing.getId(), payload, taskCode);
                } catch (Exception e) {
                    LOGGER.warn("Failed to insert outbox event for item update {}, will be retried by scheduler",
                        existing.getId(), e);
                }

                // 结构化发布由外层事务在提交后统一通知；outbox 仍作为通知失败时的恢复兜底。
                if (!command.isDeferTaskNotification()) {
                    triggerPythonTaskByObjectKey(taskEntity, objectKey,
                        existing.getKnowledgeType(), effectiveSourceType);
                }

                TaskDetailVO taskDetail = TaskConverter.toDetail(taskEntity);

                AsyncOperationResultVO result = new AsyncOperationResultVO();
                result.setRequestStatus("updated");
                result.setOperation("item_update");
                result.setResourceType("item");
                result.setResourceId(existing.getId());
                result.setDocKey(resolveDocKey(existing));
                result.setTask(TaskConverter.toTaskRef(taskDetail));

                ResourceStateVO resourceState = new ResourceStateVO();
                resourceState.setItemStatus("draft");
                resourceState.setParseStatus("pending");
                resourceState.setVectorStatus("pending");
                resourceState.setIndexStatus("pending");
                resourceState.setLatestVersion("v" + newVersion);
                resourceState.setEffectiveVersion("v" + (scheduled ? oldEffectiveVersion : newVersion));
                result.setResourceState(resourceState);

                NextActionVO nextAction = new NextActionVO();
                nextAction.setAction("poll_task");
                nextAction.setTaskQueryUrl("/rag/tasks/" + taskDetail.getTaskCode());
                nextAction.setResourceQueryUrl("/rag/items/" + existing.getId());
                nextAction.setSuggestPollIntervalMs(Integer.valueOf(2000));
                result.setNextAction(nextAction);

                return result;
            }
        }

        // 1. 将文本内容写入 MinIO（作为 .md 文件交由解析管线处理）
        byte[] contentBytes = command.getContent().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String fileHash = DigestUtil.md5Hex(contentBytes);
        String fileName = command.getItemTitle() + ".md";
        String objectKey = "raw/" + command.getKbId() + "/" + fileHash + "_" + fileName;
        objectStorage.putObject(objectKey, contentBytes, "text/markdown");

        // 2. 构造记录
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("kbId", command.getKbId());
        record.put("itemTitle", command.getItemTitle());
        record.put("knowledgeType", command.getKnowledgeType() == null ? "document" : command.getKnowledgeType());
        record.put("sourceType", command.getSourceType() == null ? "api_push" : command.getSourceType());
        record.put("description", command.getDescription());
        record.put("tags", command.getTags());
        record.put("metadata", command.getMetadata());
        record.put("parentId", command.getParentId() != null ? command.getParentId() : 0L);
        // V1.4 审批判态：按 (团队, 上传者角色) 决定初始态，不信任前端传参
        record.put("reviewStatus", resolveReviewStatus(command.getKbId()));
        // V2 归属：团队 ID + 创建者落库（文本/API/MCP/导入创建统一从此处写入）
        Long ownerTeamId = resolveKbTeamId(command.getKbId());
        if (ownerTeamId != null) {
            record.put("teamId", ownerTeamId);
        }
        Long creatorId = resolveCurrentUserId();
        if (creatorId != null) {
            record.put("createdBy", creatorId);
        }
        record.put("objectKey", objectKey);
        // v1.9: 存储 contentHash 用于外部更新场景的增量检测
        record.put("contentHash", fileHash);
        // v1.37: 无论业务是否提供外部 ID，都写入稳定 docKey；未提供时由服务端生成并回传。
        record.put("sourceRef", docKey);
        record.put("docKey", docKey);

        // 存储文档级预设模版到 kb_item.ext_attrs
        String presetTemplate = command.getPresetTemplate();
        if (presetTemplate != null && !presetTemplate.isBlank()) {
            cn.hutool.json.JSONObject itemExt = new cn.hutool.json.JSONObject();
            itemExt.set("presetTemplate", presetTemplate);
            record.put("extAttrs", itemExt.toString());
        }

        // P1: 合并业务扩展属性到 ext_attrs（如 severity/module_name/affected_versions）
        if (command.getExtAttrs() != null && !command.getExtAttrs().isEmpty()) {
            cn.hutool.json.JSONObject itemExt;
            String existing = (String) record.get("extAttrs");
            if (existing != null && !existing.isBlank()) {
                itemExt = JSONUtil.parseObj(existing);
            } else {
                itemExt = new cn.hutool.json.JSONObject();
            }
            itemExt.putAll(command.getExtAttrs());
            record.put("extAttrs", itemExt.toString());
        }

        // v2.2: 文档密级写入 ext_attrs（校验值域，非法值忽略）
        if (command.getClassificationLevel() != null) {
            String level = command.getClassificationLevel().trim().toLowerCase();
            if ("normal".equals(level) || "sensitive".equals(level) || "restricted".equals(level)) {
                cn.hutool.json.JSONObject itemExt;
                String existing = (String) record.get("extAttrs");
                itemExt = (existing != null && !existing.isBlank())
                    ? JSONUtil.parseObj(existing) : new cn.hutool.json.JSONObject();
                itemExt.set("classificationLevel", level);
                record.put("extAttrs", itemExt.toString());
            }
        }

        // v1.6: 合并衰减参数到 ext_attrs
        if (command.getDecayModel() != null || command.getDecayHalfLifeDays() != null
                || command.getInitialConfidence() != null || command.getStaleThreshold() != null) {
            cn.hutool.json.JSONObject itemExt;
            String existing = (String) record.get("extAttrs");
            if (existing != null && !existing.isBlank()) {
                itemExt = JSONUtil.parseObj(existing);
            } else {
                itemExt = new cn.hutool.json.JSONObject();
            }
            if (command.getDecayModel() != null) {
                itemExt.set("decayModel", command.getDecayModel());
            }
            if (command.getDecayHalfLifeDays() != null) {
                itemExt.set("decayHalfLifeDays", command.getDecayHalfLifeDays());
            }
            if (command.getInitialConfidence() != null) {
                itemExt.set("initialConfidence", command.getInitialConfidence());
            }
            if (command.getStaleThreshold() != null) {
                itemExt.set("staleThreshold", command.getStaleThreshold());
            }
            record.put("extAttrs", itemExt.toString());
        }

        cn.hutool.json.JSONObject identityExt;
        String currentExtAttrs = (String) record.get("extAttrs");
        identityExt = currentExtAttrs == null || currentExtAttrs.isBlank()
            ? JSONUtil.createObj() : JSONUtil.parseObj(currentExtAttrs);
        identityExt.set("docKey", docKey);
        record.put("extAttrs", identityExt.toString());

        knowledgeItemRepository.createTextItem(record);

        Long itemId = (Long) record.get("itemId");
        // V1.4 管理员豁免留痕
        writeBypassAuditIfNeeded(itemId, command.getKbId(), (String) record.get("reviewStatus"));

        // 保存版本记录（v1.36：原文 hash + 配置指纹）
        knowledgeItemRepository.saveVersion(itemId, "v1", null, "API 文本录入",
            fileHash, knowledgeBaseRepository.getConfigSnapshot(command.getKbId()));

        // 3. 创建异步任务
        String taskCode = "TASK_ITEM_" + itemId + "_" + IdUtil.fastSimpleUUID().substring(0, 8).toUpperCase();
        String kbBaseConfig = knowledgeBaseRepository.getConfigSnapshot(command.getKbId());
        String mergedConfig = mergeRuntimeConfig(kbBaseConfig, command.getPresetTemplate(), command.getPresetOverrides());
        String payload = buildTaskPayload(command.getKbId(), itemId, null,
            objectKey, deriveParseMode(objectKey), mergedConfig,
            command.getKnowledgeType(), effectiveSourceType,
            docKey, null, command.getItemTitle(), null);
        TaskEntity taskEntity = taskRepository.saveTask(
            taskCode, TaskType.PARSE, TaskStatus.PENDING, itemId, null,
            effectiveSourceType, payload);

        try {
            outboxEventRepository.insertEvent("item_created", itemId, payload, taskCode);
        } catch (Exception e) {
            LOGGER.warn("Failed to insert outbox event for item {}, will be retried by scheduler", itemId, e);
        }

        // 结构化发布由外层事务在提交后统一通知；outbox 仍作为通知失败时的恢复兜底。
        if (!command.isDeferTaskNotification()) {
            triggerPythonTaskByObjectKey(taskEntity, objectKey,
                command.getKnowledgeType(), effectiveSourceType);
        }

        TaskDetailVO taskDetail = TaskConverter.toDetail(taskEntity);

        // 4. 构造响应
        AsyncOperationResultVO result = new AsyncOperationResultVO();
        result.setRequestStatus("accepted");
        result.setOperation("item_create");
        result.setResourceType("item");
        result.setResourceId(itemId);
        result.setDocKey(docKey);
        result.setTask(TaskConverter.toTaskRef(taskDetail));

        ResourceStateVO resourceState = new ResourceStateVO();
        resourceState.setItemStatus("draft");
        resourceState.setParseStatus("pending");
        resourceState.setVectorStatus("pending");
        resourceState.setIndexStatus("pending");
        resourceState.setLatestVersion("v1");
        resourceState.setEffectiveVersion("v0");
        result.setResourceState(resourceState);

        NextActionVO nextAction = new NextActionVO();
        nextAction.setAction("poll_task");
        nextAction.setTaskQueryUrl("/rag/tasks/" + taskDetail.getTaskCode());
        nextAction.setResourceQueryUrl("/rag/items/" + itemId);
        nextAction.setSuggestPollIntervalMs(Integer.valueOf(2000));
        result.setNextAction(nextAction);

        return result;
    }

    /**
     * 更新知识对象元数据。
     *
     * @param itemId  知识对象 ID
     * @param command 更新命令
     * @return 更新后的知识对象详情
     */
    public KnowledgeItemDetailVO updateItem(Long itemId, UpdateKnowledgeItemCommand command) {
        KnowledgeItemEntity existing = knowledgeItemRepository.findById(itemId);
        if (existing == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge item not found");
        }
        long incomingSize = uploadFileSize(command.getFileBytes(), command.getFileSize());
        if (incomingSize > 0) {
            String fileHash = command.getFileStreamSupplier() != null
                ? withUploadStream(command.getFileStreamSupplier(), KnowledgeItemDomainService::md5Hex)
                : DigestUtil.md5Hex(command.getFileBytes());
            String objectKey = "raw/" + existing.getKbId() + "/" + fileHash + "_" + command.getFileName();
            if (command.getFileStreamSupplier() != null) {
                withUploadStream(command.getFileStreamSupplier(), in -> {
                    objectStorage.putObject(objectKey, in, incomingSize, command.getContentType());
                    return null;
                });
            } else {
                objectStorage.putObject(objectKey, command.getFileBytes(), command.getContentType());
            }
            int newVersion = (existing.getCurrentVersion() != null ? existing.getCurrentVersion() : 0) + 1;
            int oldEffectiveVersion = existing.getEffectiveVersion() != null ? existing.getEffectiveVersion() : 1;
            // 定时生效排期（选项 A）：仅管理员/作者可设置；currentVersion 前进，effectiveVersion 保持旧值。
            String effectiveAt = normalizeEffectiveAt(command.getEffectiveAt());
            boolean scheduled = effectiveAt != null;
            if (scheduled && !canManageSchedule(existing, resolveCurrentUserId())) {
                throw new BizException(ErrorCodes.FORBIDDEN,
                    "仅文档作者或管理员可设置版本定时生效");
            }
            knowledgeItemRepository.updateVersion(itemId, newVersion,
                scheduled ? oldEffectiveVersion : newVersion);
            // 文件已替换：递增内容版本，使该库旧检索缓存失效。
            // 排期版本入库的新 chunk 为 is_effective=0、旧版本仍在生效，本轮没有可见变化，
            // 故不 bumpContent；到点翻转回调里再 bump（见 syncRollbackEffectiveVersion）。
            if (!scheduled) {
                aclVersionService.bumpContent(existing.getKbId());
            }
            // 更新审批轻量版：团队开审批且当前为已发布态时，把内容打回 in_review，
            // 新版本解析入库后需重新审批才 published（接受更新期间该文档短暂不可检索）。
            // CAS 仅对 published 生效：admin 豁免/已在审批中的条目不受影响。
            // bypassed=true 表示管理员/超管豁免（与上传判态一致），不打断；普通成员才打回待审
            // 排期版本不改审批态：旧版本仍生效，整条打回 in_review 会让旧版本一起从检索消失。
            if (!scheduled && !reviewPolicyService.resolveInitialStatus(resolveItemTeamId(existing)).bypassed()) {
                int rows = knowledgeItemRepository.updateReviewStatus(itemId,
                        ReviewStatus.PUBLISHED.getCode(), ReviewStatus.IN_REVIEW.getCode(),
                        null, "文件内容更新，重新进入审批", null);
                if (rows > 0) {
                    LOGGER.info("【更新审批】文件内容更新打回待审 | itemId={} | newVersion={}", itemId, newVersion);
                }
            }
            String kbBaseConfig = knowledgeBaseRepository.getConfigSnapshot(existing.getKbId());
            String itemPreset = getItemPresetTemplate(itemId);
            String mergedConfig = mergeRuntimeConfig(kbBaseConfig, itemPreset);
            if (scheduled) {
                knowledgeItemRepository.saveVersionScheduled(itemId, "v" + newVersion,
                    existing.getFileId(), "文件替换更新（排期 " + effectiveAt + " 生效）",
                    fileHash, mergedConfig, effectiveAt, "scheduled");
                LOGGER.info("【版本排期】新版本已入库待生效 | itemId={} | version=v{} | effectiveAt={}",
                    itemId, newVersion, effectiveAt);
            } else {
                knowledgeItemRepository.saveVersion(itemId, "v" + newVersion, existing.getFileId(),
                    "文件替换更新", fileHash, mergedConfig);
            }
            String srcType = existing.getSourceType() != null ? existing.getSourceType() : "api_push";
            String payload = buildTaskPayload(existing.getKbId(), itemId, existing.getFileId(),
                objectKey, deriveParseMode(objectKey), mergedConfig,
                existing.getKnowledgeType(), srcType,
                fileHash, null, command.getItemTitle(), null, newVersion, effectiveAt);
            String taskCode = "TASK_ITEM_" + itemId + "_" + IdUtil.fastSimpleUUID().substring(0, 8).toUpperCase();
            TaskEntity taskEntity = taskRepository.saveTask(
                taskCode, TaskType.PARSE, TaskStatus.PENDING, itemId, existing.getFileId(),
                srcType, payload);
            triggerPythonTaskByObjectKey(taskEntity, objectKey,
                existing.getKnowledgeType(), srcType);
        }
        // 领域层负责 DTO → 仓储参数转换
        String extAttrs = null;
        boolean hasUpdate = command.getTags() != null || command.getMetadata() != null
                || command.getClassificationLevel() != null
                || command.getDecayModel() != null || command.getDecayHalfLifeDays() != null
                || command.getInitialConfidence() != null || command.getStaleThreshold() != null;
        if (hasUpdate) {
            cn.hutool.json.JSONObject attrs;
            String existingExt = knowledgeItemRepository.findExtAttrs(itemId);
            if (existingExt != null && !existingExt.isEmpty()) {
                try {
                    attrs = JSONUtil.parseObj(existingExt);
                } catch (Exception ignore) {
                    attrs = JSONUtil.createObj();
                }
            } else {
                attrs = JSONUtil.createObj();
            }
            if (command.getTags() != null) {
                attrs.set("tags", command.getTags());
            }
            if (command.getMetadata() != null) {
                attrs.set("metadata", command.getMetadata());
            }
            // v2.2: 文档密级（校验值域，非法值忽略）
            if (command.getClassificationLevel() != null) {
                String level = command.getClassificationLevel().trim().toLowerCase();
                if ("normal".equals(level) || "sensitive".equals(level) || "restricted".equals(level)) {
                    attrs.set("classificationLevel", level);
                }
            }
            // v1.6: 合并衰减参数
            if (command.getDecayModel() != null) {
                attrs.set("decayModel", command.getDecayModel());
            }
            if (command.getDecayHalfLifeDays() != null) {
                attrs.set("decayHalfLifeDays", command.getDecayHalfLifeDays());
            }
            if (command.getInitialConfidence() != null) {
                attrs.set("initialConfidence", command.getInitialConfidence());
            }
            if (command.getStaleThreshold() != null) {
                attrs.set("staleThreshold", command.getStaleThreshold());
            }
            extAttrs = attrs.toString();
        }
        knowledgeItemRepository.updateMeta(itemId,
            command.getItemTitle(),
            command.getDescription(),
            command.getVisibilityScope(),
            command.getParentId(),
            extAttrs);
        KnowledgeItemEntity updated = knowledgeItemRepository.findById(itemId);
        return KnowledgeItemConverter.toDetail(updated, knowledgeItemRepository.findFileAsset(updated != null ? updated.getFileId() : null));
    }

    /**
     * 移动知识对象到目标文件夹。
     *
     * @param itemId         知识对象 ID
     * @param targetParentId 目标父文件夹 ID
     */
    public void moveItem(Long itemId, Long targetParentId) {
        KnowledgeItemEntity existing = knowledgeItemRepository.findById(itemId);
        if (existing == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge item not found");
        }
        knowledgeItemRepository.updateMeta(itemId, null, null, null, targetParentId, null);
        LOGGER.info("【知识条目】对象已移动 | itemId={} | targetParentId={}", itemId, targetParentId);
    }

    /**
     * 重命名知识对象。
     *
     * @param itemId  知识对象 ID
     * @param newName 新名称
     */
    public void renameItem(Long itemId, String newName) {
        KnowledgeItemEntity existing = knowledgeItemRepository.findById(itemId);
        if (existing == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge item not found");
        }
        knowledgeItemRepository.updateMeta(itemId, newName, null, null, null, null);
        LOGGER.info("【知识条目】对象已重命名 | itemId={} | newName={}", itemId, newName);
    }

    /**
     * 逻辑删除知识对象。
     *
     * @param itemId 知识对象 ID
     */
    public void deleteItem(Long itemId) {
        KnowledgeItemEntity existing = knowledgeItemRepository.findById(itemId);
        if (existing == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge item not found");
        }
        knowledgeItemRepository.softDelete(itemId);
        String taskCode = "TASK_DEL_" + itemId + "_" + IdUtil.fastSimpleUUID().substring(0, 8).toUpperCase();
        taskRepository.saveTask(taskCode, TaskType.CLEANUP, TaskStatus.PENDING, itemId, existing.getFileId(), SourceType.UPLOAD);
        try {
            pythonServiceGateway.notifyTask(taskCode);
        } catch (Exception e) {
            LOGGER.warn("【知识条目】通知Python CLEANUP任务失败，将由补偿调度器兜底 | taskCode={}", taskCode, e);
        }
        LOGGER.info("【知识条目】对象已删除 | itemId={} | cleanupTask={}", itemId, taskCode);
    }

    /**
     * 外部删除补偿：对比 DB 中已有的 items 与外部数据源当前返回的 sourceRefs，
     * 将 DB 中存在但外部已删除的 items 软删除。
     *
     * <p>设计依据：{@code RAG数据同步设计文档（飞书-Jira-外部系统）.md} §6.6</p>
     *
     * @param kbId           知识库 ID
     * @param sourceType     数据源类型（feishu/jira/api_push）
     * @param currentRefs    外部系统当前返回的 sourceRef 集合（null 或空表示跳过补偿）
     * @return 被软删除的 itemId 列表（可能为空列表）
     */
    public List<Long> reconcileExternalItems(Long kbId, String sourceType, Set<String> currentRefs) {
        if (kbId == null || sourceType == null || sourceType.isBlank() || currentRefs == null || currentRefs.isEmpty()) {
            LOGGER.info("External reconcile skipped: kbId={}, sourceType={}, currentRefs size={}",
                kbId, sourceType, currentRefs != null ? currentRefs.size() : 0);
            return new ArrayList<>();
        }

        List<KnowledgeItemEntity> dbItems = knowledgeItemRepository.findByKbIdAndSourceType(kbId, sourceType);
        if (dbItems.isEmpty()) {
            LOGGER.info("External reconcile: no DB items found for kbId={}, sourceType={}", kbId, sourceType);
            return new ArrayList<>();
        }

        List<Long> deletedIds = new ArrayList<>();
        for (KnowledgeItemEntity item : dbItems) {
            String sourceRef = item.getSourceRef();
            if (sourceRef == null || sourceRef.isBlank()) {
                // 没有 sourceRef 的 item 无法对比，跳过
                continue;
            }
            if (!currentRefs.contains(sourceRef)) {
                LOGGER.info("External reconcile: soft-deleting orphan itemId={}, title={}, sourceRef={}",
                    item.getId(), item.getTitle(), sourceRef);
                // 复用正常条目删除链路：软删除 + 创建 CLEANUP 任务 + 通知 Python，
                // 同步清理 Qdrant/OpenSearch/Neo4j 图数据与孤儿实体向量，避免陈旧数据泄漏。
                deleteItem(item.getId());
                deletedIds.add(item.getId());
            }
        }

        LOGGER.info("External reconcile complete: kbId={}, sourceType={}, total={}, deleted={}",
            kbId, sourceType, dbItems.size(), deletedIds.size());
        return deletedIds;
    }

    /** 兼容旧调用：枚举入参转 code 后委托字符串重载。 */
    public List<Long> reconcileExternalItems(Long kbId, SourceType sourceType, Set<String> currentRefs) {
        return reconcileExternalItems(kbId, sourceType == null ? null : sourceType.getCode(), currentRefs);
    }

    /**
     * 查询知识对象详情。
     *
     * @param itemId 知识对象 ID
     * @return 详情 VO
     */
    public KnowledgeItemDetailVO getItemDetail(Long itemId) {
        KnowledgeItemEntity entity = knowledgeItemRepository.findById(itemId);
        if (entity == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge item not found");
        }
        return KnowledgeItemConverter.toDetail(entity, knowledgeItemRepository.findFileAsset(entity.getFileId()));
    }

    /**
     * 按知识库查询知识对象列表。
     *
     * @param kbId 知识库 ID（可选）
     * @return 知识对象列表
     */
    public List<KnowledgeItemDetailVO> listItemDetails(Long kbId) {
        List<KnowledgeItemEntity> entities = knowledgeItemRepository.findByKnowledgeBaseId(kbId);
        return convertEntityList(entities);
    }

    /**
     * 多条件分页查询，返回 PageVO（MyBatis-Plus Page）。
     */
    public PageVO<KnowledgeItemDetailVO> listByFilter(Long kbId, String knowledgeType, String sourceType,
                                                       String status, String visibilityScope, Long parentId,
                                                       String keyword, int pageNo, int pageSize) {
        Page<KnowledgeItemEntity> page = knowledgeItemRepository.selectPageByFilter(
            kbId, knowledgeType, sourceType, status, visibilityScope, parentId, keyword, pageNo, pageSize);
        return PageVO.of(pageNo, pageSize, page.getTotal(), convertEntityList(page.getRecords()));
    }

    /**
     * 接收并处理任务回调。
     *
     * @param command 任务回调命令
     * @return 任务详情
     */
    public TaskDetailVO acceptTaskCallback(TaskCallbackCommand command) {
        LOGGER.info("【RAG任务】处理任务回调 | taskCode={} | taskStatus={}", command.getTaskCode(), command.getTaskStatus());
        TaskEntity taskEntity = taskRepository.updateTaskResult(
            command.getTaskCode(), TaskStatus.fromCode(command.getTaskStatus()), command.getDetail());
        if (taskEntity == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Task not found");
        }
        syncItemStatus(taskEntity);
        handleVersionSwitch(taskEntity, command);
        syncRollbackEffectiveVersion(taskEntity, command);
        LOGGER.info("【RAG任务】任务回调处理完成 | taskCode={} | taskStatus={}", command.getTaskCode(), command.getTaskStatus());
        return TaskConverter.toDetail(taskEntity);
    }

    /**
     * 内容版本回滚成功后，把 kb_item.effective_version 同步到目标版本，
     * 保证 DB 元数据与实际生效的 chunk 版本一致，并使该库检索缓存失效。
     */
    private void syncRollbackEffectiveVersion(TaskEntity taskEntity, TaskCallbackCommand command) {
        if (taskEntity.getTaskType() != TaskType.ROLLBACK
                || !TaskStatus.SUCCESS.getCode().equals(command.getTaskStatus())
                || taskEntity.getItemId() == null) {
            return;
        }
        String rawPayload = taskEntity.getPayload();
        if (rawPayload == null || rawPayload.isBlank()) {
            return;
        }
        try {
            JSONObject payloadObj = JSONUtil.parseObj(rawPayload);
            Integer contentVersion = payloadObj.getInt("contentVersion");
            if (contentVersion == null || contentVersion < 1) {
                return;
            }
            KnowledgeItemEntity item = knowledgeItemRepository.findById(taskEntity.getItemId());
            if (item == null) {
                return;
            }
            // current_version 保持不变（历史已递增到最新），仅把生效版本指针回退
            knowledgeItemRepository.updateVersion(item.getId(), item.getCurrentVersion(), contentVersion);
            aclVersionService.bumpContent(item.getKbId());
            LOGGER.info("【版本回滚】生效版本已同步 | item={} | effectiveVersion={}", item.getId(), contentVersion);
        } catch (Exception e) {
            LOGGER.warn("【版本回滚】生效版本同步失败 | taskCode={} | msg={}",
                taskEntity.getTaskCode(), e.getMessage());
        }
    }

    /**
     * 索引版本切换：仅由最终 INDEX 子任务成功时执行。REINDEX 任务本身只负责派生
     * 子任务，不能在子任务完成前切换版本。
     */
    private void handleVersionSwitch(TaskEntity taskEntity, TaskCallbackCommand command) {
        if (taskEntity.getItemId() == null || taskEntity.getTaskType() != TaskType.INDEX) {
            return;
        }
        if (!TaskStatus.SUCCESS.getCode().equals(command.getTaskStatus())) {
            return;
        }
        TaskType taskType = taskEntity.getTaskType();
        String rawPayload = taskEntity.getPayload();
        if (rawPayload == null || rawPayload.isBlank()) {
            return;
        }
        try {
            JSONObject payloadObj = JSONUtil.parseObj(rawPayload);
            String targetVersion = payloadObj.getStr("targetVersion");
            if (targetVersion == null || targetVersion.isBlank()) {
                return;
            }
            KnowledgeItemEntity item = knowledgeItemRepository.findById(taskEntity.getItemId());
            if (item == null) {
                return;
            }
            int newVersion = (item.getCurrentVersion() != null ? item.getCurrentVersion() : 0) + 1;
            knowledgeItemRepository.updateVersion(item.getId(), newVersion, newVersion);
            // 索引版本切换：内容已变化，递增内容版本使旧检索缓存失效
            aclVersionService.bumpContent(item.getKbId());
            String versionLabel = "v" + newVersion;
            String changeDesc = (taskType == TaskType.REINDEX ? "reindex" : "index")
                + " targetVersion=" + targetVersion;
            // v1.36：索引/reindex 版本以配置指纹区分（原文未变，raw_hash 留空）
            knowledgeItemRepository.saveVersion(item.getId(), versionLabel, taskEntity.getFileId(), changeDesc,
                null, knowledgeBaseRepository.getConfigSnapshot(item.getKbId()));
            LOGGER.info("handleVersionSwitch item={} version={} targetVersion={} taskType={} taskCode={}",
                item.getId(), versionLabel, targetVersion, taskType.getCode(), taskEntity.getTaskCode());
        } catch (Exception e) {
            LOGGER.warn("handleVersionSwitch failed for task {}: {}", taskEntity.getTaskCode(), e.getMessage());
        }
    }

    /**
     * 重试失败任务。
     *
     * @param taskCode 任务编码
     * @return 任务详情
     */
    public TaskDetailVO retryTask(String taskCode) {
        TaskEntity taskEntity = taskRepository.findByCode(taskCode);
        if (taskEntity == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Task not found");
        }
        String code = taskEntity.getTaskStatus() != null ? taskEntity.getTaskStatus().getCode() : null;
        if (!"failed".equals(code) && !"ignored".equals(code) && !"trigger_failed".equals(code)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Only failed/ignored tasks can be retried");
        }
        taskRepository.resetToRetry(taskCode);
        KnowledgeItemEntity item = knowledgeItemRepository.findById(taskEntity.getItemId());
        if (item != null) {
            String objectKey = KnowledgeItemConverter.toDetail(item, knowledgeItemRepository.findFileAsset(item.getFileId())).getObjectKey();
            String srcType = item.getSourceType();
            triggerPythonTaskByObjectKey(taskEntity, objectKey, item.getKnowledgeType(), srcType);
        }
        TaskEntity updated = taskRepository.findByCode(taskCode);
        return TaskConverter.toDetail(updated);
    }

    /**
     * 查找 item 的第一个活跃任务（pending/processing）。
     */
    private TaskEntity findByActiveItemId(Long itemId) {
        List<TaskEntity> tasks = taskRepository.findByItemId(itemId);
        for (TaskEntity task : tasks) {
            String code = task.getTaskStatus() != null ? task.getTaskStatus().getCode() : null;
            if ("pending".equals(code) || "processing".equals(code)) {
                return task;
            }
        }
        return null;
    }

    @Async
    private void triggerPythonTask(TaskEntity taskEntity, String objectKey, CreateKnowledgeItemCommand command) {
        try {
            pythonServiceGateway.notifyTask(taskEntity.getTaskCode());
        } catch (Exception exception) {
            LOGGER.warn("Notify Python task failed, task will be retried by scheduler. taskCode={}", taskEntity.getTaskCode(), exception);
            taskRepository.resetToRetry(taskEntity.getTaskCode());
        }
    }

    private void triggerPythonTaskByObjectKey(TaskEntity taskEntity, String objectKey, String knowledgeType, String sourceType) {
        try {
            pythonServiceGateway.notifyTask(taskEntity.getTaskCode());
        } catch (Exception exception) {
            LOGGER.warn("Retry notify Python task failed. taskCode={}", taskEntity.getTaskCode(), exception);
        }
    }

    /**
     * 审批通过后为已存在的条目下发入库任务（V2 审批与入库解耦）。
     *
     * <p>首次上传时若条目处于 in_review/approved（需审批），不会建任务；审批通过后由审批用例
     * 调用本方法，按条目已持久化的信息重建与首次上传一致的 PARSE payload，完成建任务 + outbox
     * + 触发 Python。幂等：同一 item 已有 pending/processing 任务时直接返回既有 taskCode，
     * 避免重复审批或并发触发产生双任务。</p>
     *
     * @param itemId 知识条目 ID
     * @return 任务 code；若条目不存在或无文件可处理则返回 null
     */
    public String enqueueIngestForItem(Long itemId) {
        KnowledgeItemEntity item = knowledgeItemRepository.findById(itemId);
        if (item == null) {
            LOGGER.warn("【审批入库】条目不存在，跳过下发 | itemId={}", itemId);
            return null;
        }
        if (taskRepository.hasActiveTaskForItem(itemId)) {
            TaskEntity existing = findByActiveItemId(itemId);
            LOGGER.info("【审批入库】已有活跃任务，跳过重复下发 | itemId={} | taskCode={}",
                itemId, existing == null ? null : existing.getTaskCode());
            return existing == null ? null : existing.getTaskCode();
        }
        KnowledgeItemDetailVO detail = KnowledgeItemConverter.toDetail(
            item, knowledgeItemRepository.findFileAsset(item.getFileId()));
        String objectKey = detail == null ? null : detail.getObjectKey();
        String sourceTypeCode = item.getSourceType() == null ? "upload" : item.getSourceType();
        String kbBaseConfig = knowledgeBaseRepository.getConfigSnapshot(item.getKbId());
        String itemPreset = getItemPresetTemplate(itemId);
        String mergedConfig = mergeRuntimeConfig(kbBaseConfig, itemPreset);
        String taskCode = "TASK_ITEM_" + itemId + "_" + IdUtil.fastSimpleUUID().substring(0, 8).toUpperCase();
        String payload = buildTaskPayload(item.getKbId(), itemId, item.getFileId(),
            objectKey, deriveParseMode(objectKey), mergedConfig,
            item.getKnowledgeType(), sourceTypeCode,
            item.getSourceRef(), null, item.getTitle(), null);
        TaskEntity task = taskRepository.saveTask(
            taskCode, TaskType.PARSE, TaskStatus.PENDING, itemId, item.getFileId(),
            sourceTypeCode, payload);
        try {
            outboxEventRepository.insertEvent("item_created", itemId, payload, taskCode);
        } catch (Exception e) {
            LOGGER.warn("【审批入库】outbox 写入失败，将由调度补偿 | itemId={} | reason={}", itemId, e.getMessage());
        }
        triggerPythonTaskByObjectKey(task, objectKey, item.getKnowledgeType(), sourceTypeCode);
        LOGGER.info("【审批入库】已下发入库任务 | itemId={} | taskCode={}", itemId, taskCode);
        return taskCode;
    }

    /**
     * Derive parse mode from object key extension.
     */
    private static String deriveParseMode(String objectKey) {
        if (objectKey == null) {
            return "text";
        }
        String lower = objectKey.toLowerCase();
        if (lower.endsWith(".pdf")) return "pdf";
        if (lower.endsWith(".docx")) return "docx";
        if (lower.endsWith(".doc")) return "doc";
        if (lower.endsWith(".xlsx")) return "xlsx";
        if (lower.endsWith(".xls")) return "xls";
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "html";
        if (lower.endsWith(".md") || lower.endsWith(".markdown")) return "md";
        if (lower.endsWith(".png")) return "mixed";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "mixed";
        if (lower.endsWith(".tiff") || lower.endsWith(".tif")) return "mixed";
        if (lower.endsWith(".bmp")) return "mixed";
        return "text";
    }

    /**
     * 构造任务 payload JSON，嵌入 KB 配置快照供 Python 使用。
     */
    String buildTaskPayload(Long kbId, Long itemId, Long fileId,
                                   String objectKey, String parseMode, String configJson,
                                   String knowledgeType, String sourceType,
                                   String sourceRef, String sourceUrl, String itemTitle,
                                   String targetVersion) {
        return buildTaskPayload(kbId, itemId, fileId, objectKey, parseMode, configJson,
            knowledgeType, sourceType, sourceRef, sourceUrl, itemTitle, targetVersion, 1);
    }

    /**
     * 构造任务 payload（带内容版本号）。
     *
     * @param contentVersion 内容版本序号；Python ingest 据此写 chunk.version_no 与 chunk_id 版本段，
     *                       并在写库后翻转该 item 的生效版本标记（is_effective）。
     */
    String buildTaskPayload(Long kbId, Long itemId, Long fileId,
                                   String objectKey, String parseMode, String configJson,
                                   String knowledgeType, String sourceType,
                                   String sourceRef, String sourceUrl, String itemTitle,
                                   String targetVersion, int contentVersion) {
        return buildTaskPayload(kbId, itemId, fileId, objectKey, parseMode, configJson,
            knowledgeType, sourceType, sourceRef, sourceUrl, itemTitle, targetVersion,
            contentVersion, null);
    }

    /**
     * 构造任务 payload（带生效排期）。
     *
     * @param effectiveAt 非空时下发 {@code deferEffective=true}：Python 入库写 chunk is_effective=0、
     *                    跳过第 7.5 步翻转，旧版本保持生效，直到定时翻转任务执行。
     */
    String buildTaskPayload(Long kbId, Long itemId, Long fileId,
                                   String objectKey, String parseMode, String configJson,
                                   String knowledgeType, String sourceType,
                                   String sourceRef, String sourceUrl, String itemTitle,
                                   String targetVersion, int contentVersion, String effectiveAt) {
        var payload = JSONUtil.createObj();
        payload.set("contentVersion", contentVersion);
        if (effectiveAt != null && !effectiveAt.isBlank()) {
            payload.set("deferEffective", true);
            payload.set("effectiveAt", effectiveAt);
        }
        if (configJson != null && !configJson.isBlank() && !"{}".equals(configJson)) {
            payload.set("configSnapshot", JSONUtil.parseObj(configJson));
        }
        if (kbId != null) payload.set("kbId", kbId);
        // V2 归属：团队 ID 随任务下发，Python 入库写 kb_item_chunk.team_id 及向量/全文索引 payload
        Long teamId = resolveKbTeamId(kbId);
        if (teamId != null) payload.set("teamId", teamId);
        if (itemId != null) payload.set("itemId", itemId);
        if (fileId != null) payload.set("fileId", fileId);
        if (objectKey != null) payload.set("objectKey", objectKey);
        if (parseMode != null) payload.set("parseMode", parseMode);
        if (knowledgeType != null && !knowledgeType.isBlank()) payload.set("knowledgeType", knowledgeType);
        if (sourceType != null && !sourceType.isBlank()) payload.set("sourceType", sourceType);
        if (sourceRef != null && !sourceRef.isBlank()) payload.set("sourceRef", sourceRef);
        if (sourceUrl != null && !sourceUrl.isBlank()) payload.set("sourceUrl", sourceUrl);
        if (itemTitle != null && !itemTitle.isBlank()) payload.set("itemTitle", itemTitle);
        if (targetVersion != null && !targetVersion.isBlank()) {
            payload.set("targetVersion", targetVersion);
        }
        payload.set("multimodalConfig", buildMultimodalConfig(configJson));
        payload.set("multimodalEmbeddingConfig", buildMultimodalEmbeddingConfig(configJson));
        // 语义分块：KB 级开关 + 文件处理模型（kb_model）解析后随任务下发
        JSONObject semanticChunkConfig = resolveSemanticChunkConfig(configJson);
        if (semanticChunkConfig != null && !semanticChunkConfig.isEmpty()) {
            payload.set("semanticChunkConfig", semanticChunkConfig);
        }
        // 内嵌图片 VLM/OCR 增强：仅认 KB 级配置，未配置时不写入（Python 不会回退环境变量）
        appendEmbeddedImageVlmOptions(payload, configJson);
        // 音频 ASR：KB 级开关 + asr 模型（kb_model）解析后随任务下发
        JSONObject asrConfig = resolveAsrConfig(configJson);
        if (asrConfig != null && !asrConfig.isEmpty()) {
            payload.set("asrConfig", asrConfig);
        }
        // 文本 Embedding 模型统一由页面(kb_model)配置：从 KB ext_attrs.embeddingModel 查表解析
        // model/apiUrl/apiKey 随任务下发给 Python 入库链路，不再依赖 Python 配置文件。
        JSONObject embeddingConfig = buildEmbeddingConfig(configJson);
        if (embeddingConfig != null && !embeddingConfig.isEmpty()) {
            payload.set("embeddingConfig", embeddingConfig);
        }
        return payload.toString();
    }

    /**
     * 构造文本 Embedding 模型配置（向量化）。
     *
     * <p>优先级：KB ext_attrs.embeddingModel → kb_model 查表；无默认兜底（配置统一走页面）。
     * 解析不到返回 null，Python 侧应避免用零向量污染索引并明确报错。</p>
     *
     * @param configJson KB 配置快照 JSON（ext_attrs），可为 null
     * @return embeddingConfig JSON（model/apiUrl/apiKey），或 null
     */
    private JSONObject buildEmbeddingConfig(String configJson) {
        if (configJson == null || configJson.isBlank()) {
            return null;
        }
        try {
            JSONObject configSnapshot = JSONUtil.parseObj(configJson);
            String modelCode = configSnapshot.getStr("embeddingModel");
            if (modelCode == null || modelCode.isBlank()) {
                return null;
            }
            ModelEntity modelEntity = modelRepository.findByCode(modelCode);
            if (modelEntity == null || modelEntity.getIsEnabled() != 1
                || !"embedding".equals(modelEntity.getModelType())) {
                LOGGER.warn("Embedding model not found/disabled in kb_model: {}", modelCode);
                return null;
            }
            var result = JSONUtil.createObj();
            result.set("model", modelEntity.getModelCode());
            if (modelEntity.getApiUrl() != null && !modelEntity.getApiUrl().isBlank()) {
                result.set("apiUrl", modelEntity.getApiUrl());
            }
            if (modelEntity.getApiKeyRef() != null && !modelEntity.getApiKeyRef().isBlank()) {
                String resolvedKey = apiKeyResolver.resolve(modelEntity.getApiKeyRef());
                if (resolvedKey != null && !resolvedKey.isBlank()) {
                    result.set("apiKey", resolvedKey);
                }
            }
            // 每模型限流（kb_model.ext_config）：随任务下发，Python 入库链路按此限额做跨副本限流。
            int maxCc = ModelRateLimitConfig.maxConcurrency(modelEntity.getExtConfig());
            int qps = ModelRateLimitConfig.qps(modelEntity.getExtConfig());
            if (maxCc > 0) {
                result.set("maxConcurrency", maxCc);
            }
            if (qps > 0) {
                result.set("qps", qps);
            }
            LOGGER.info("Resolved embedding config from kb_model: modelCode={} | maxCc={} | qps={}",
                    modelEntity.getModelCode(), maxCc, qps);
            return result;
        } catch (Exception e) {
            LOGGER.warn("Failed to resolve embedding model from kb_model", e);
            return null;
        }
    }

    /**
     * 构造语义分块配置（KB 级开关 + file_processing 模型）。
     *
     * <p>仅在 KB ext_attrs.enableSemanticChunk=true 且已配置启用的 file_processing 模型时返回配置；
     * 其余情况返回 null，由 Python 侧自动降级为段落分块，不影响正常入库。</p>
     *
     * @param configJson KB 配置快照 JSON（ext_attrs），可为 null
     * @return semanticChunkConfig JSON，未启用或模型不可用时返回 null
     */
    public JSONObject resolveSemanticChunkConfig(String configJson) {
        if (configJson == null || configJson.isBlank()) return null;
        try {
            JSONObject configSnapshot = JSONUtil.parseObj(configJson);
            if (!Boolean.TRUE.equals(configSnapshot.getBool("enableSemanticChunk"))) return null;
            String modelCode = configSnapshot.getStr("fileProcessingModel");
            if (modelCode == null || modelCode.isBlank()) return null;
            ModelEntity modelEntity = modelRepository.findByCode(modelCode);
            if (modelEntity == null || modelEntity.getIsEnabled() != 1
                || !"file_processing".equals(modelEntity.getModelType())) {
                LOGGER.warn("Semantic chunk model not available: modelCode={}", modelCode);
                return null;
            }
            var result = JSONUtil.createObj();
            result.set("enabled", true);
            result.set("model", modelEntity.getModelCode());
            if (modelEntity.getApiUrl() != null && !modelEntity.getApiUrl().isBlank()) {
                result.set("apiUrl", modelEntity.getApiUrl());
            }
            if (modelEntity.getApiKeyRef() != null && !modelEntity.getApiKeyRef().isBlank()) {
                String resolvedKey = apiKeyResolver.resolve(modelEntity.getApiKeyRef());
                if (resolvedKey != null && !resolvedKey.isBlank()) {
                    result.set("apiKey", resolvedKey);
                }
            }
            LOGGER.info("Resolved semantic chunk config from kb_model: modelCode={}", modelEntity.getModelCode());
            return result;
        } catch (Exception e) {
            LOGGER.warn("Failed to resolve semantic chunk config from KB config", e);
            return null;
        }
    }

    /**
     * 构造音频 ASR 配置（KB 级开关 + asr 模型）。
     *
     * <p>未配置 {@code enableAsr} 时返回 null，由 Python 回退部署级 env 默认值；
     * 显式关闭或开关打开但模型不可用时返回 {@code enabled=false}，避免误用全局配置。</p>
     *
     * @param configJson KB 配置快照 JSON（ext_attrs），可为 null
     * @return asrConfig JSON，未配置时返回 null
     */
    public JSONObject resolveAsrConfig(String configJson) {
        if (configJson == null || configJson.isBlank()) return null;
        try {
            JSONObject configSnapshot = JSONUtil.parseObj(configJson);
            Boolean enable = configSnapshot.getBool("enableAsr");
            if (enable == null) return null;
            if (!enable) {
                return JSONUtil.createObj().set("enabled", false);
            }
            String modelCode = configSnapshot.getStr("asrModel");
            if (modelCode != null && !modelCode.isBlank()) {
                ModelEntity modelEntity = modelRepository.findByCode(modelCode);
                if (modelEntity != null && modelEntity.getIsEnabled() == 1
                    && "asr".equals(modelEntity.getModelType())) {
                    var result = JSONUtil.createObj();
                    result.set("enabled", true);
                    result.set("model", modelEntity.getModelCode());
                    if (modelEntity.getApiUrl() != null && !modelEntity.getApiUrl().isBlank()) {
                        result.set("apiUrl", modelEntity.getApiUrl());
                    }
                    if (modelEntity.getApiKeyRef() != null && !modelEntity.getApiKeyRef().isBlank()) {
                        String resolvedKey = apiKeyResolver.resolve(modelEntity.getApiKeyRef());
                        if (resolvedKey != null && !resolvedKey.isBlank()) {
                            result.set("apiKey", resolvedKey);
                        }
                    }
                    LOGGER.info("Resolved ASR config from kb_model: modelCode={}", modelEntity.getModelCode());
                    return result;
                }
                LOGGER.warn("ASR model not available: modelCode={}", modelCode);
            } else {
                LOGGER.warn("ASR enabled but no asrModel configured in KB ext_attrs");
            }
            return JSONUtil.createObj().set("enabled", false);
        } catch (Exception e) {
            LOGGER.warn("Failed to resolve ASR config from KB config", e);
            return null;
        }
    }

    /** 将 KB 级内嵌图片 VLM/OCR 选项写入任务 payload（未配置时不写入；Python 侧只认任务/知识库配置，不再回退环境变量）。 */
    private void appendEmbeddedImageVlmOptions(JSONObject payload, String configJson) {
        if (configJson == null || configJson.isBlank()) return;
        try {
            JSONObject configSnapshot = JSONUtil.parseObj(configJson);
            Boolean enable = configSnapshot.getBool("enableEmbeddedImageVlm");
            if (enable != null) payload.set("enableEmbeddedImageVlm", enable);
            String mode = configSnapshot.getStr("embeddedImageVlmMode");
            if (mode != null && ("describe".equals(mode) || "ocr".equals(mode))) {
                payload.set("embeddedImageVlmMode", mode);
            }
            Integer maxImages = configSnapshot.getInt("embeddedImageVlmMaxImages");
            if (maxImages != null) {
                payload.set("embeddedImageVlmMaxImages", Math.max(0, Math.min(100, maxImages)));
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to resolve embedded image VLM options from KB config", e);
        }
    }

    /**
     * 构造多模态 LLM 配置。
     *
     * <p>优先级：KB ext_attrs.multimodalModel → kb_model 查表；未配置或模型不可用时返回 enabled=false。
     * 不再回退 yml/配置文件兜底（模型配置唯一来源为模型管理页）。</p>
     *
     * @param configJson KB 配置快照 JSON（ext_attrs），可为 null
     * @return multimodalConfig JSON
     */
    private JSONObject buildMultimodalConfig(String configJson) {
        // 1. 优先从 KB ext_attrs.multimodalModel → kb_model 查表
        if (configJson != null && !configJson.isBlank()) {
            try {
                JSONObject configSnapshot = JSONUtil.parseObj(configJson);
                String multimodalModelCode = configSnapshot.getStr("multimodalModel");
                if (multimodalModelCode != null && !multimodalModelCode.isBlank()) {
                    ModelEntity modelEntity = modelRepository.findByCode(multimodalModelCode);
                    if (modelEntity != null && modelEntity.getIsEnabled() == 1
                        && "multimodal".equals(modelEntity.getModelType())) {
                        var result = JSONUtil.createObj();
                        result.set("enabled", true);
                        result.set("model", modelEntity.getModelCode());
                        if (modelEntity.getApiUrl() != null && !modelEntity.getApiUrl().isBlank()) {
                            result.set("apiUrl", modelEntity.getApiUrl());
                        }
                        if (modelEntity.getApiKeyRef() != null && !modelEntity.getApiKeyRef().isBlank()) {
                            String resolvedKey = apiKeyResolver.resolve(modelEntity.getApiKeyRef());
                            if (resolvedKey != null && !resolvedKey.isBlank()) {
                                result.set("apiKey", resolvedKey);
                            }
                        }
                        LOGGER.info("Resolved multimodal config from kb_model: modelCode={}", modelEntity.getModelCode());
                        return result;
                    }
                }
            } catch (Exception e) {
                LOGGER.warn("Failed to resolve multimodal model from KB config", e);
            }
        }

        // 2. 未配置或模型不可用：明确关闭（无配置文件兜底）
        var result = JSONUtil.createObj();
        result.set("enabled", false);
        return result;
    }

    /**
     * 构造多模态 Embedding 配置（图片向量化）。
     *
     * <p>KB ext_attrs.enableImageEmbedding 显式为 false 时直接禁用（默认关）；
     * 存量配置缺该字段时维持既有行为以兼容。开启后优先级：
     * ext_attrs.multimodalEmbeddingModel → kb_model 查表
     * → ext_attrs.multimodalModel（同模型做 description + embedding）
     * → 禁用（不再回退 yml/配置文件兜底）。</p>
     *
     * @param configJson KB 配置快照 JSON（ext_attrs），可为 null
     * @return multimodalEmbeddingConfig JSON
     */
    private JSONObject buildMultimodalEmbeddingConfig(String configJson) {
        // 1. 优先从 KB ext_attrs.multimodalEmbeddingModel → kb_model 查表
        if (configJson != null && !configJson.isBlank()) {
            try {
                JSONObject configSnapshot = JSONUtil.parseObj(configJson);
                if (Boolean.FALSE.equals(configSnapshot.getBool("enableImageEmbedding"))) {
                    return JSONUtil.createObj().set("enabled", false);
                }
                String embeddingModelCode = configSnapshot.getStr("multimodalEmbeddingModel");
                if (embeddingModelCode != null && !embeddingModelCode.isBlank()) {
                    ModelEntity modelEntity = modelRepository.findByCode(embeddingModelCode);
                    if (modelEntity != null && modelEntity.getIsEnabled() == 1
                        && "multimodal_embedding".equals(modelEntity.getModelType())) {
                        var result = JSONUtil.createObj();
                        result.set("enabled", true);
                        result.set("model", modelEntity.getModelCode());
                        if (modelEntity.getApiUrl() != null && !modelEntity.getApiUrl().isBlank()) {
                            result.set("apiUrl", modelEntity.getApiUrl());
                        }
                        if (modelEntity.getApiKeyRef() != null && !modelEntity.getApiKeyRef().isBlank()) {
                            String resolvedKey = apiKeyResolver.resolve(modelEntity.getApiKeyRef());
                            if (resolvedKey != null && !resolvedKey.isBlank()) {
                                result.set("apiKey", resolvedKey);
                            }
                        }
                        LOGGER.info("Resolved multimodal embedding config from kb_model: modelCode={}",
                                modelEntity.getModelCode());
                        return result;
                    }
                }

                // 2. 回退到 ext_attrs.multimodalModel（同模型做 description + embedding）
                String multimodalModelCode = configSnapshot.getStr("multimodalModel");
                if (multimodalModelCode != null && !multimodalModelCode.isBlank()) {
                    ModelEntity modelEntity = modelRepository.findByCode(multimodalModelCode);
                    if (modelEntity != null && modelEntity.getIsEnabled() == 1
                        && "multimodal".equals(modelEntity.getModelType())) {
                        var result = JSONUtil.createObj();
                        result.set("enabled", true);
                        result.set("model", modelEntity.getModelCode());
                        if (modelEntity.getApiUrl() != null && !modelEntity.getApiUrl().isBlank()) {
                            result.set("apiUrl", modelEntity.getApiUrl());
                        }
                        if (modelEntity.getApiKeyRef() != null && !modelEntity.getApiKeyRef().isBlank()) {
                            String resolvedKey = apiKeyResolver.resolve(modelEntity.getApiKeyRef());
                            if (resolvedKey != null && !resolvedKey.isBlank()) {
                                result.set("apiKey", resolvedKey);
                            }
                        }
                        LOGGER.info("Resolved multimodal embedding config via multimodal model fallback: modelCode={}",
                                modelEntity.getModelCode());
                        return result;
                    }
                }
            } catch (Exception e) {
                LOGGER.warn("Failed to resolve multimodal embedding model from KB config", e);
            }
        }

        // 3. 未配置或模型不可用：明确关闭（无配置文件兜底）
        var result = JSONUtil.createObj();
        result.set("enabled", false);
        return result;
    }

    private void syncItemStatus(TaskEntity taskEntity) {
        if (taskEntity.getItemId() == null) {
            return;
        }
        // 清理/删索引任务不代表条目内容状态：条目此时可能已软删（is_deleted=1），
        // 回调 success 若按入库成功处理会把 status 刷回 active，污染已删记录。
        if (taskEntity.getTaskType() == TaskType.CLEANUP || taskEntity.getTaskType() == TaskType.DELETE_INDEX) {
            return;
        }
        String taskStatus = taskEntity.getTaskStatus() != null ? taskEntity.getTaskStatus().getCode() : null;
        if ("success".equals(taskStatus)) {
            knowledgeItemRepository.updateStatuses(taskEntity.getItemId(), "active", "success", "success", "success");
            // V2：仅主入库任务成功后，才把「已批准待入库」推进到「已发布」。
            // 用 PARSE 任务类型限定，避免 summary/chunk_question 等旁路任务 success 时提前发布。
            TaskType taskType = taskEntity.getTaskType();
            boolean primaryIngest = taskType == null || taskType == TaskType.PARSE || taskType == TaskType.REINDEX;
            if (primaryIngest) {
                // CAS 只在当前为 approved_pending_index 时生效：直接发布的条目不受影响，未审条目不会误发布。
                int rows = knowledgeItemRepository.updateReviewStatus(
                    taskEntity.getItemId(),
                    ReviewStatus.APPROVED_PENDING_INDEX.getCode(), ReviewStatus.PUBLISHED.getCode(),
                    null, null, null);
                if (rows > 0) {
                    LOGGER.info("【审批入库】入库成功，approved_pending_index -> published | itemId={} | taskCode={}",
                        taskEntity.getItemId(), taskEntity.getTaskCode());
                }
            }
            return;
        }
        if ("failed".equals(taskStatus)) {
            knowledgeItemRepository.updateStatuses(taskEntity.getItemId(), "failed", "failed", "pending", "pending");
            return;
        }
        if ("processing".equals(taskStatus) || "pending".equals(taskStatus)) {
            knowledgeItemRepository.updateStatuses(taskEntity.getItemId(), "draft", taskStatus, "pending", "pending");
        }
    }

    /**
     * 触发知识对象重建索引（reindex）。
     * 新建一个 reindex 类型的 task 并立即触发 Python Worker。
     *
     * @param itemId 知识对象 ID
     * @return 任务详情
     */
    public AsyncOperationResultVO reindex(Long itemId) {
        KnowledgeItemEntity item = knowledgeItemRepository.findById(itemId);
        if (item == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge item not found");
        }
        String kbBaseConfig = knowledgeBaseRepository.getConfigSnapshot(item.getKbId());
        String itemPreset = getItemPresetTemplate(itemId);
        String mergedConfig = mergeRuntimeConfig(kbBaseConfig, itemPreset);
        TaskEntity task = taskRepository.createReindexTask(
            itemId, item.getFileId(), item.getKbId(), mergedConfig, item.getSourceRef());
        try {
            outboxEventRepository.insertEvent("reindex_requested", itemId, mergedConfig, task.getTaskCode());
        } catch (Exception e) {
            LOGGER.warn("Failed to insert outbox event for reindex item {}, will be retried by scheduler", itemId, e);
        }
        KnowledgeItemDetailVO detail = KnowledgeItemConverter.toDetail(item, knowledgeItemRepository.findFileAsset(item.getFileId()));
        triggerPythonTaskByObjectKey(task, detail.getObjectKey(), item.getKnowledgeType(),
            item.getSourceType());

        AsyncTaskRefVO taskRef = new AsyncTaskRefVO();
        taskRef.setTaskId(task.getId());
        taskRef.setTaskCode(task.getTaskCode());
        taskRef.setTaskType(task.getTaskType() != null ? task.getTaskType().getCode() : null);
        taskRef.setTaskStatus(task.getTaskStatus() != null ? task.getTaskStatus().getCode() : null);

        AsyncOperationResultVO result = new AsyncOperationResultVO();
        result.setRequestStatus("accepted");
        result.setOperation("reindex");
        result.setResourceType("knowledge_item");
        result.setResourceId(itemId);
        result.setTask(taskRef);
        return result;
    }

    /**
     * 查询知识对象版本列表（G-1）。
     *
     * @param itemId 知识对象 ID
     * @return 版本列表
     */
    public List<ItemVersionVO> listVersions(Long itemId) {
        KnowledgeItemEntity item = knowledgeItemRepository.findById(itemId);
        if (item == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "Knowledge item not found");
        }
        List<ItemVersionEntity> entities = knowledgeItemRepository.findVersionsByItemId(itemId);
        List<ItemVersionVO> voList = new ArrayList<>(entities.size());
        for (ItemVersionEntity e : entities) {
            voList.add(KnowledgeItemConverter.toVersionVO(e));
        }
        return voList;
    }

    /**
     * 更新切片文本并触发重建 embedding + index。
     *
     * @param itemId    知识对象 ID
     * @param chunkId   切片 ID
     * @param chunkText 新文本
     * @return 异步操作结果
     */
    public AsyncOperationResultVO updateChunk(Long itemId, Long chunkId, String chunkText) {
        ItemChunkEntity oldChunk = requireChunkOfItem(itemId, chunkId);
        // 快照上一版文本（先落快照、后建任务，保证回滚时旧文本不丢失）
        if (oldChunk.getChunkText() != null && !oldChunk.getChunkText().isBlank()) {
            knowledgeItemRepository.saveChunkRevision(oldChunk, resolveCurrentUserId());
        }
        ItemChunkEntity chunk = knowledgeItemRepository.updateChunkText(chunkId, chunkText);
        if (chunk == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "Chunk not found");
        }
        // 创建 reembed 任务，从 MySQL chunks 重新 embedding + 双写，传递 KB 配置快照
        Long kbId = chunk.getKbId();
        String kbBaseConfig = knowledgeBaseRepository.getConfigSnapshot(kbId);
        String itemPreset = getItemPresetTemplate(itemId);
        String mergedConfig = mergeRuntimeConfig(kbBaseConfig, itemPreset);
        TaskEntity task = taskRepository.createReembedTask(itemId, kbId, mergedConfig);
        try {
            outboxEventRepository.insertEvent("chunk_rebuilt", itemId, mergedConfig, task.getTaskCode());
        } catch (Exception e) {
            LOGGER.warn("Failed to insert outbox event for chunk_edit item {}, will be retried", itemId, e);
        }
        triggerPythonTaskByObjectKey(task, null, null, null);

        AsyncTaskRefVO taskRef = new AsyncTaskRefVO();
        taskRef.setTaskId(task.getId());
        taskRef.setTaskCode(task.getTaskCode());
        taskRef.setTaskType(task.getTaskType() != null ? task.getTaskType().getCode() : null);
        taskRef.setTaskStatus(task.getTaskStatus() != null ? task.getTaskStatus().getCode() : null);

        AsyncOperationResultVO result = new AsyncOperationResultVO();
        result.setRequestStatus("accepted");
        result.setOperation("chunk_edit");
        result.setResourceType("item_chunk");
        result.setResourceId(chunkId);
        result.setTask(taskRef);
        return result;
    }

    /**
     * 删除单条切片并触发 Qdrant + ES 清理。
     *
     * @param itemId  知识对象 ID
     * @param chunkId 切片 ID
     * @return 异步操作结果
     */
    public AsyncOperationResultVO deleteChunk(Long itemId, Long chunkId) {
        // 先读取并校验归属：路径 itemId 必须与 chunk 所属 item 一致，防止跨条目删除
        ItemChunkEntity chunk = knowledgeItemRepository.findChunkById(chunkId);
        if (chunk == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "Chunk not found");
        }
        if (!Objects.equals(itemId, chunk.getItemId())) {
            throw new BizException(ErrorCodes.FORBIDDEN, "Chunk does not belong to item");
        }
        // 原子条件软删除，再次校验 itemId，避免 TOCTOU
        int deleted = knowledgeItemRepository.softDeleteChunk(itemId, chunkId);
        if (deleted == 0) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "Chunk not found");
        }
        // 创建 delete_index 任务，通知 Python 清理 Qdrant + ES + Neo4j。
        // vectorIds 用于向量索引删除，chunkIds 用于 Neo4j 图删除（Chunk.chunk_id）。
        // 两者语义分离，避免历史/重建数据因 vector_id 与 Neo4j chunk_id 不一致而删不掉图数据。
        List<String> vectorIds = List.of(chunk.getVectorId());
        List<String> chunkIds;
        if (chunk.getChunkId() != null && !chunk.getChunkId().isBlank()) {
            chunkIds = List.of(chunk.getChunkId());
        } else {
            // chunk_id 缺失（历史数据）：历史上 vector_id 与 Neo4j chunk_id 同源，
            // 回退 vector_id 才能正确删除历史图数据；迁移脚本已从 vector_id 回填 chunk_id。
            LOGGER.warn("【知识条目】chunk_id 缺失，图删除回退 vector_id | itemId={} chunkId={}", itemId, chunkId);
            chunkIds = List.of(chunk.getVectorId());
        }
        TaskEntity task = taskRepository.createDeleteIndexTask(itemId, null, vectorIds, chunkIds);
        triggerPythonTaskByObjectKey(task, null, null, null);

        AsyncTaskRefVO taskRef = new AsyncTaskRefVO();
        taskRef.setTaskId(task.getId());
        taskRef.setTaskCode(task.getTaskCode());
        taskRef.setTaskType(task.getTaskType() != null ? task.getTaskType().getCode() : null);
        taskRef.setTaskStatus(task.getTaskStatus() != null ? task.getTaskStatus().getCode() : null);

        AsyncOperationResultVO result = new AsyncOperationResultVO();
        result.setRequestStatus("accepted");
        result.setOperation("chunk_delete");
        result.setResourceType("item_chunk");
        result.setResourceId(chunkId);
        result.setTask(taskRef);
        return result;
    }

    /**
     * 查询知识对象的分块列表（MyBatis-Plus 分页）。
     */
    public PageVO<ItemChunkVO> listChunks(Long itemId, int pageNo, int pageSize) {
        Page<ItemChunkEntity> page = knowledgeItemRepository.listChunksByItemId(itemId, pageNo, pageSize);
        List<ItemChunkVO> vos = new ArrayList<>(page.getRecords().size());
        for (ItemChunkEntity e : page.getRecords()) {
            ItemChunkVO vo = new ItemChunkVO();
            vo.setId(e.getId());
            vo.setItemId(e.getItemId());
            vo.setKbId(e.getKbId());
            vo.setChunkText(e.getChunkText());
            vo.setChunkNo(e.getChunkNo());
            vo.setChunkType(e.getChunkType() != null ? e.getChunkType().getCode() : null);
            vo.setSectionTitle(e.getSectionTitle());
            vo.setSourcePage(e.getSourcePage());
            vo.setChunkSummary(e.getChunkSummary());
            vo.setCharCount(e.getCharCount());
            vos.add(vo);
        }
        return PageVO.of(pageNo, pageSize, page.getTotal(), vos);
    }

    /**
     * 查询分块的历史修订快照列表。
     *
     * @param itemId  知识对象 ID
     * @param chunkId 分块 ID
     * @return 快照列表（最新在前）
     */
    public List<ChunkRevisionVO> listChunkRevisions(Long itemId, Long chunkId) {
        requireChunkOfItem(itemId, chunkId);
        List<ChunkRevisionEntity> entities = knowledgeItemRepository.findChunkRevisionsByChunkId(chunkId);
        List<ChunkRevisionVO> vos = new ArrayList<>(entities.size());
        for (ChunkRevisionEntity e : entities) {
            ChunkRevisionVO vo = new ChunkRevisionVO();
            vo.setId(e.getId());
            vo.setChunkId(e.getChunkId());
            vo.setItemId(e.getItemId());
            vo.setKbId(e.getKbId());
            vo.setChunkNo(e.getChunkNo());
            vo.setChunkText(e.getChunkText());
            vo.setRevisedBy(e.getRevisedBy());
            vo.setCreatedAt(e.getCreatedAt() != null ? e.getCreatedAt().toString() : null);
            vos.add(vo);
        }
        return vos;
    }

    /**
     * 回滚分块到指定快照版本。
     * <p>复用 {@link #updateChunk} 的 reembed 链路：把旧文本再走一遍编辑逻辑，
     * 同时自动生成一条「回滚前当前文本」的新快照，保证回滚本身也可回溯。</p>
     *
     * @param itemId     知识对象 ID
     * @param chunkId    分块 ID
     * @param revisionId 快照 ID
     * @return 异步操作结果
     */
    public AsyncOperationResultVO rollbackChunk(Long itemId, Long chunkId, Long revisionId) {
        ChunkRevisionEntity revision = knowledgeItemRepository.findChunkRevisionById(revisionId);
        if (revision == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "Chunk revision not found: " + revisionId);
        }
        if (!Objects.equals(chunkId, revision.getChunkId())) {
            throw new BizException(ErrorCodes.FORBIDDEN, "Revision does not belong to chunk");
        }
        if (!Objects.equals(itemId, revision.getItemId())) {
            throw new BizException(ErrorCodes.FORBIDDEN, "Revision does not belong to item");
        }
        return updateChunk(itemId, chunkId, revision.getChunkText());
    }

    /**
     * 批量重解析知识库（策略/模型升级后回填）。
     * <p>复用 {@code createReembedTask} + {@code triggerPythonTaskByObjectKey} 链路，
     * 跳过已存在 pending/processing reembed 任务的 item，避免重复触发。</p>
     *
     * @param kbId    知识库 ID
     * @param itemIds 白名单（可为 null，表示全库）
     * @return {total, submitted, skipped}
     */
    public Map<String, Object> reparseByKb(Long kbId, List<Long> itemIds) {
        List<KnowledgeItemEntity> items = knowledgeItemRepository.findItemsByKbId(kbId);
        if (itemIds != null && !itemIds.isEmpty()) {
            Set<Long> whitelist = new HashSet<>(itemIds);
            items = items.stream().filter(i -> whitelist.contains(i.getId())).collect(Collectors.toList());
        }
        if (items.size() > 100) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                "批量重解析单次上限 100 条，当前 " + items.size() + " 条，请缩小范围或分批执行");
        }
        int submitted = 0;
        int skipped = 0;
        for (KnowledgeItemEntity item : items) {
            if (hasActiveReembedTask(item.getId())) {
                skipped++;
                continue;
            }
            String kbBaseConfig = knowledgeBaseRepository.getConfigSnapshot(item.getKbId());
            String itemPreset = getItemPresetTemplate(item.getId());
            String mergedConfig = mergeRuntimeConfig(kbBaseConfig, itemPreset);
            TaskEntity task = taskRepository.createReembedTask(item.getId(), item.getKbId(), mergedConfig);
            try {
                outboxEventRepository.insertEvent("chunk_rebuilt", item.getId(), mergedConfig, task.getTaskCode());
            } catch (Exception e) {
                LOGGER.warn("Failed to insert outbox event for reparse item {}, will be retried", item.getId(), e);
            }
            triggerPythonTaskByObjectKey(task, null, null, null);
            submitted++;
        }
        LOGGER.info("【知识条目】批量重解析完成 | kbId={} | total={} | submitted={} | skipped={}",
                kbId, items.size(), submitted, skipped);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", items.size());
        result.put("submitted", submitted);
        result.put("skipped", skipped);
        return result;
    }

    /**
     * 判断 item 是否已存在进行中的 reembed 任务。
     */
    private boolean hasActiveReembedTask(Long itemId) {
        List<TaskEntity> tasks = taskRepository.findByItemId(itemId);
        for (TaskEntity t : tasks) {
            if (t.getTaskType() == TaskType.REEMBED
                    && (t.getTaskStatus() == TaskStatus.PENDING || t.getTaskStatus() == TaskStatus.PROCESSING)) {
                return true;
            }
        }
        return false;
    }

    private ItemChunkEntity requireChunkOfItem(Long itemId, Long chunkId) {
        ItemChunkEntity chunk = knowledgeItemRepository.findChunkById(chunkId);
        if (chunk == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "Chunk not found");
        }
        if (!Objects.equals(itemId, chunk.getItemId())) {
            throw new BizException(ErrorCodes.FORBIDDEN, "Chunk does not belong to item");
        }
        return chunk;
    }

    /**
     * 解析并校验定时生效时间。
     *
     * <p>返回规范化字符串 {@code yyyy-MM-dd HH:mm:ss}（与 kb_item_version.effective_at 列及
     * 仓储层 now() 比较格式一致）；null/空白表示不排期（立即生效，存量行为）。</p>
     *
     * <p>硬性校验（中台定契约）：必须是合法时间且严格晚于当前时刻。过去时间拒绝，
     * 避免"排期"变成隐式的立即发布；格式错误直接 BAD_REQUEST，不静默降级为立即生效。</p>
     */
    private String normalizeEffectiveAt(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String text = raw.trim().replace('T', ' ');
        // 允许带毫秒/时区后缀时截断到秒，保持与 DB datetime 比较格式一致。
        int dot = text.indexOf('.');
        if (dot > 0) {
            text = text.substring(0, dot);
        }
        java.time.LocalDateTime parsed;
        try {
            parsed = java.time.LocalDateTime.parse(text,
                java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        } catch (Exception e) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                "effectiveAt 格式非法，应为 yyyy-MM-dd HH:mm:ss 或 ISO 8601");
        }
        if (!parsed.isAfter(java.time.LocalDateTime.now())) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                "effectiveAt 必须晚于当前时间");
        }
        return parsed.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
    }

    /**
     * 判断当前操作人是否有权为版本设置排期 / 预览未生效版本。
     *
     * <p>一期口径：作者（createdBy/ownerId 命中当前用户）或管理员（StpUtil 带 admin 角色）。
     * 无登录上下文时视为无权限（fail-closed）。</p>
     */
    public boolean canManageSchedule(Long itemId) {
        KnowledgeItemEntity item = knowledgeItemRepository.findById(itemId);
        return item != null && canManageSchedule(item, resolveCurrentUserId());
    }

    private boolean canManageSchedule(KnowledgeItemEntity item, Long currentUserId) {
        if (currentUserId == null) {
            return false;
        }
        if (item.getCreatedBy() != null && currentUserId.equals(item.getCreatedBy())) {
            return true;
        }
        if (item.getOwnerId() != null && currentUserId.equals(item.getOwnerId())) {
            return true;
        }
        try {
            return cn.dev33.satoken.stp.StpUtil.hasRole("admin");
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 解析当前操作人 userId（无登录上下文时返回 null）。
     *
     * <p>优先走 {@code CurrentIdentityProvider}（同时支持内部登录会话与跨系统 Bearer 调用，
     * 且对 admin 配置账号等非数字 userId 安全）；不可用时再回退 Sa-Token 登录态，
     * 兼容登录 ID 经 Redis 反序列化后为字符串（数字串）的情况。</p>
     */
    private Long resolveCurrentUserId() {
        try {
            Long fromIdentity = currentIdentityProvider == null ? null : currentIdentityProvider.getCurrentUserId();
            if (fromIdentity != null) {
                return fromIdentity;
            }
            cn.dev33.satoken.stp.StpUtil.checkLogin();
            Object id = cn.dev33.satoken.stp.StpUtil.getLoginId();
            if (id instanceof Number) {
                return ((Number) id).longValue();
            }
            if (id instanceof String str && !str.isBlank()) {
                return Long.parseLong(str.trim());
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 取消一个尚未到点的版本排期（scheduled → canceled）。
     *
     * <p>已 fired（翻转任务已投递）或已生效的版本不可取消，返回 false。
     * 取消后该版本 chunk 仍是 is_effective=0，不进入检索；如需重新排期可用新版本上传流程。</p>
     */
    public boolean cancelScheduledEffective(Long itemId, String versionNo) {
        KnowledgeItemEntity item = knowledgeItemRepository.findById(itemId);
        if (item == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "Knowledge item not found");
        }
        if (!canManageSchedule(item, resolveCurrentUserId())) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅文档作者或管理员可取消版本排期");
        }
        int rows = knowledgeItemRepository.cancelScheduledVersion(itemId, versionNo);
        if (rows > 0) {
            LOGGER.info("【版本排期】已取消 | itemId={} | versionNo={}", itemId, versionNo);
        }
        return rows > 0;
    }

    /**
     * 回滚知识对象到历史版本（G-2）。
     * <p>设计约束：一期仅支持简单回滚，回滚动作创建新的重建任务，不能直接覆盖线上副本。</p>
     *
     * @param itemId    知识对象 ID
     * @param versionNo 目标版本号
     * @return 异步操作结果
     */
    public AsyncOperationResultVO rollbackItem(Long itemId, String versionNo) {
        KnowledgeItemEntity item = knowledgeItemRepository.findById(itemId);
        if (item == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "Knowledge item not found");
        }
        ItemVersionEntity targetVersion = knowledgeItemRepository.findVersion(itemId, versionNo);
        if (targetVersion == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND,
                "Version not found: " + versionNo + " for item " + itemId);
        }
        String taskCode = "TASK_ROLLBACK_" + itemId + "_" + IdUtil.fastSimpleUUID().substring(0, 8).toUpperCase();
        var rollbackPayload = JSONUtil.createObj();
        rollbackPayload.set("itemId", itemId);
        rollbackPayload.set("kbId", item.getKbId());
        rollbackPayload.set("targetVersion", versionNo);
        // 内容版本序号：Python 据此走「标记翻转」回滚（多版本 chunk 共存，无需重建）。
        // targetVersion 是外部版本串（如 "v3"），version_seq 才是 chunk.version_no 对应的整数。
        rollbackPayload.set("contentVersion", targetVersion.getVersionSeq());
        TaskEntity task = taskRepository.saveTask(
                taskCode, TaskType.ROLLBACK, TaskStatus.PENDING, itemId, targetVersion.getFileId(),
                SourceType.UPLOAD, rollbackPayload.toString());
        LOGGER.info("【知识条目】回滚任务已创建 | itemId={} | versionNo={} | taskCode={}", itemId, versionNo, taskCode);

        AsyncTaskRefVO taskRef = new AsyncTaskRefVO();
        taskRef.setTaskId(task.getId());
        taskRef.setTaskCode(task.getTaskCode());
        taskRef.setTaskType(task.getTaskType() != null ? task.getTaskType().getCode() : null);
        taskRef.setTaskStatus(task.getTaskStatus() != null ? task.getTaskStatus().getCode() : null);

        AsyncOperationResultVO result = new AsyncOperationResultVO();
        result.setRequestStatus("accepted");
        result.setOperation("rollback");
        result.setResourceType("knowledge_item");
        result.setResourceId(itemId);
        result.setTask(taskRef);
        return result;
    }

    /**
     * 三层配置合并：用户覆盖 ＞ 文档级预设模版 ＞ KB 基础模型配置 ＞ 全局默认值（Python 侧兜底）。
     *
     * @param kbBaseConfigJson  KB ext_attrs 中的模型配置 JSON（embedding/reranker/fileProcessing model）
     * @param presetTemplateKey 文档级预设模版 key，可为 null
     * @return 合并后的 runtime config JSON
     */
    private String mergeRuntimeConfig(String kbBaseConfigJson, String presetTemplateKey) {
        return mergeRuntimeConfig(kbBaseConfigJson, presetTemplateKey, null);
    }

    /**
     * 四层配置合并：用户覆盖 ＞ 文档级预设模版 ＞ KB 基础模型配置 ＞ 全局默认值（Python 侧兜底）。
     *
     * @param kbBaseConfigJson  KB ext_attrs 中的模型配置 JSON
     * @param presetTemplateKey 文档级预设模版 key，可为 null
     * @param presetOverrides   用户手动覆盖参数 JSON，可为 null 或空
     * @return 合并后的 runtime config JSON
     */
    private String mergeRuntimeConfig(String kbBaseConfigJson, String presetTemplateKey, String presetOverrides) {
        cn.hutool.json.JSONObject baseConfig = new cn.hutool.json.JSONObject();
        if (kbBaseConfigJson != null && !kbBaseConfigJson.isBlank() && !"{}".equals(kbBaseConfigJson)) {
            try {
                baseConfig = JSONUtil.parseObj(kbBaseConfigJson);
            } catch (Exception e) {
                LOGGER.warn("Failed to parse KB base config, using empty: {}", kbBaseConfigJson, e);
            }
        }

        cn.hutool.json.JSONObject merged = new cn.hutool.json.JSONObject();

        // Layer 1: KB base config — 仅 KB 级模型参数
        copyIfPresent(baseConfig, merged, "embeddingModel");
        copyIfPresent(baseConfig, merged, "embeddingDimension");
        copyIfPresent(baseConfig, merged, "rerankerModel");
        copyIfPresent(baseConfig, merged, "fileProcessingModel");
        copyIfPresent(baseConfig, merged, "multimodalModel");
        copyIfPresent(baseConfig, merged, "multimodalEmbeddingModel");
        // KB 级图谱开关与图谱配置：随任务快照传给 Python，供上传链路判断是否抽取/写入图谱。
        // 关闭（或缺省）时 Python 侧按 false 处理，不触碰 Neo4j，历史数据保留。
        copyIfPresent(baseConfig, merged, "enableGraph");
        copyIfPresent(baseConfig, merged, "graphConfig");

        // Layer 2: 文档级预设模版参数（覆盖同名字段）
        if (presetTemplateKey != null && !presetTemplateKey.isBlank()) {
            Map<String, Object> presetParams = presetRegistry.getPresetParams(presetTemplateKey);
            if (presetParams != null && !presetParams.isEmpty()) {
                for (Map.Entry<String, Object> entry : presetParams.entrySet()) {
                    merged.set(entry.getKey(), entry.getValue());
                }
            }
        } else {
            // 向后兼容：无预设时，将 KB ext_attrs 中旧版文档级参数也带入（过渡期）
            if (!baseConfig.isEmpty()) {
                for (Map.Entry<String, Object> entry : baseConfig.entrySet()) {
                    if (!merged.containsKey(entry.getKey())) {
                        merged.set(entry.getKey(), entry.getValue());
                    }
                }
            }
        }

        // Layer 3: 用户手动覆盖参数（最高优先级）
        if (presetOverrides != null && !presetOverrides.isBlank()) {
            try {
                cn.hutool.json.JSONObject overrides = JSONUtil.parseObj(presetOverrides);
                for (Map.Entry<String, Object> entry : overrides.entrySet()) {
                    merged.set(entry.getKey(), entry.getValue());
                }
                LOGGER.info("Applied {} user override(s) for preset {}: {}", overrides.size(), presetTemplateKey, presetOverrides);
            } catch (Exception e) {
                LOGGER.warn("Failed to parse presetOverrides, ignored: {}", presetOverrides, e);
            }
        }

        return merged.toString();
    }

    private static void copyIfPresent(cn.hutool.json.JSONObject src, cn.hutool.json.JSONObject dest, String key) {
        if (src.containsKey(key)) {
            dest.set(key, src.get(key));
        }
    }

    /**
     * 从 kb_item.ext_attrs 读取文档级预设模版 key。
     */
    private String getItemPresetTemplate(Long itemId) {
        String extAttrs = knowledgeItemRepository.findExtAttrs(itemId);
        if (extAttrs == null || extAttrs.isBlank()) {
            return null;
        }
        try {
            cn.hutool.json.JSONObject attrs = JSONUtil.parseObj(extAttrs);
            return attrs.getStr("presetTemplate");
        } catch (Exception e) {
            LOGGER.warn("Failed to parse ext_attrs for item {}, returning null", itemId, e);
            return null;
        }
    }

    /**
     * 从 ext_attrs JSON 中提取 contentHash。
     */
    private String extractContentHash(String extAttrsJson) {
        if (extAttrsJson == null || extAttrsJson.isBlank()) {
            return null;
        }
        try {
            return JSONUtil.parseObj(extAttrsJson).getStr("contentHash");
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 取文档稳定身份：新数据在 ext_attrs.docKey，存量数据回落到 sourceRef。
     * 存量 upload 行的 sourceRef 是文件 hash，只能作为历史身份展示，不再参与新逻辑。
     */
    private String resolveDocKey(KnowledgeItemEntity item) {
        if (item == null) {
            return "";
        }
        String fromExt = extractExtAttr(item.getExtAttrs(), "docKey");
        if (fromExt != null && !fromExt.isBlank()) {
            return fromExt;
        }
        return item.getSourceRef() == null ? "" : item.getSourceRef();
    }

    private String extractExtAttr(String extAttrsJson, String key) {
        if (extAttrsJson == null || extAttrsJson.isBlank()) {
            return null;
        }
        try {
            return JSONUtil.parseObj(extAttrsJson).getStr(key);
        } catch (Exception e) {
            return null;
        }
    }

    private List<KnowledgeItemDetailVO> convertEntityList(List<KnowledgeItemEntity> entities) {
        if (entities.isEmpty()) {
            return new ArrayList<>();
        }

        // 批量预加载 fileAsset（一次 DB 查询代替 N 次）
        List<Long> fileIds = entities.stream()
            .map(KnowledgeItemEntity::getFileId)
            .filter(id -> id != null)
            .distinct()
            .collect(Collectors.toList());
        Map<Long, FileAssetEntity> fileAssetMap = knowledgeItemRepository.findFileAssetsBatch(fileIds);

        // 批量预加载子节点计数（一次 DB 查询代替 N 次）
        List<Long> folderIds = entities.stream()
            .filter(e -> "folder".equals(e.getKnowledgeType()))
            .map(KnowledgeItemEntity::getId)
            .collect(Collectors.toList());
        Map<Long, Integer> childrenCountMap = knowledgeItemRepository.countChildrenBatch(folderIds);

        List<KnowledgeItemDetailVO> voList = new ArrayList<>(entities.size());
        for (KnowledgeItemEntity entity : entities) {
            FileAssetEntity fileAsset = fileAssetMap.get(entity.getFileId());
            KnowledgeItemDetailVO vo = KnowledgeItemConverter.toDetail(entity, fileAsset);
            // 文件夹节点附带子节点计数
            if ("folder".equals(entity.getKnowledgeType())) {
                vo.setChildrenCount(childrenCountMap.getOrDefault(entity.getId(), 0));
            }
            voList.add(vo);
        }
        return voList;
    }

    /**
     * 创建文件夹。
     *
     * @param kbId     所属知识库 ID
     * @param name     文件夹名称
     * @param parentId 父文件夹 ID（null/0 表示根）
     * @return 创建的文件夹详情
     */
    public KnowledgeItemDetailVO createFolder(Long kbId, String name, Long parentId) {
        if (!knowledgeBaseRepository.existsById(kbId)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge base does not exist");
        }
        KnowledgeItemEntity entity = new KnowledgeItemEntity();
        entity.setKbId(kbId);
        entity.setTeamId(resolveKbTeamId(kbId));
        Long creatorId = resolveCurrentUserId();
        entity.setCreatedBy(creatorId);
        entity.setOwnerId(creatorId);
        entity.setTitle(name);
        entity.setKnowledgeType("folder");
        entity.setIngestMode("none");
        entity.setSourceType(SourceType.MANUAL_INPUT);
        entity.setStatus("active");
        entity.setParseStatus("skipped");
        entity.setVectorStatus("skipped");
        entity.setIndexStatus("skipped");
        entity.setIsDeleted(0);
        entity.setVisibilityScope("team");
        entity.setParentId(parentId != null && parentId != 0L ? parentId : null);
        knowledgeItemRepository.saveEntity(entity);
        LOGGER.info("【知识条目】文件夹已创建 | itemId={} | kbId={} | name={}", entity.getId(), kbId, name);
        return KnowledgeItemConverter.toDetail(entity, null);
    }

    /**
     * 获取文件夹的层级路径（面包屑）。
     *
     * @param itemId 知识对象 ID
     * @return 从根到当前节点父级的路径列表
     */
    public List<KnowledgeItemDetailVO> getPathChain(Long itemId) {
        if (itemId == null) {
            return new ArrayList<>();
        }
        List<KnowledgeItemEntity> chain = knowledgeItemRepository.findPathChain(itemId);
        List<KnowledgeItemDetailVO> result = new ArrayList<>(chain.size());
        for (KnowledgeItemEntity entity : chain) {
            result.add(KnowledgeItemConverter.toDetail(entity, null));
        }
        return result;
    }

    // ==================== V1.4 审批判态 ====================

    /** 根据知识库所属团队与上传者角色，计算新条目的初始审批态（不带扫描裁决）。 */
    private String resolveReviewStatus(Long kbId) {
        return resolveReviewStatus(kbId, ScanVerdict.CLEAN);
    }

    /** 取知识库所属团队（冗余归属字段的唯一权威来源）。 */
    private Long resolveKbTeamId(Long kbId) {
        if (kbId == null) {
            return null;
        }
        com.airag.infrastructure.entity.KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(kbId);
        return kb == null ? null : kb.getTeamId();
    }

    /** 取条目所属团队：优先条目自身冗余 team_id，缺失时回查知识库归属。 */
    private Long resolveItemTeamId(KnowledgeItemEntity item) {
        if (item == null) {
            return null;
        }
        if (item.getTeamId() != null) {
            return item.getTeamId();
        }
        return resolveKbTeamId(item.getKbId());
    }

    /** 根据团队、上传者角色与预审扫描裁决，计算新条目的初始审批态（V2）。 */
    private String resolveReviewStatus(Long kbId, ScanVerdict verdict) {
        Long teamId = resolveKbTeamId(kbId);
        TeamReviewPolicyService.InitialStatus initial = reviewPolicyService.resolveInitialStatus(teamId, verdict);
        LOGGER.info("【审批判态】新条目 | kbId={} | teamId={} | verdict={} | reviewStatus={} | bypassed={} | role={}",
                kbId, teamId, verdict, initial.reviewStatus(), initial.bypassed(),
                initial.role() == null ? "n/a" : initial.role().getCode());
        return initial.reviewStatus();
    }

    /** 管理员豁免（published 且 bypassed）时写审计留痕，失败不阻断上传。 */
    private void writeBypassAuditIfNeeded(Long itemId, Long kbId, String reviewStatus) {
        if (itemId == null || !ReviewStatus.PUBLISHED.getCode().equals(reviewStatus)) {
            return;
        }
        Long teamId = resolveKbTeamId(kbId);
        TeamReviewPolicyService.InitialStatus initial = reviewPolicyService.resolveInitialStatus(teamId);
        if (!initial.bypassed()) {
            return;
        }
        try {
            ReviewAuditEntity audit = new ReviewAuditEntity();
            audit.setItemId(itemId);
            audit.setFromStatus(ReviewStatus.DRAFT.getCode());
            audit.setToStatus(ReviewStatus.PUBLISHED.getCode());
            audit.setActor(resolveCurrentUserId() == null ? "unknown" : String.valueOf(resolveCurrentUserId()));
            audit.setAction("admin_bypass");
            audit.setComment("团队审批开启，管理员上传直接发布（角色="
                    + (initial.role() == null ? "platform-admin" : initial.role().getCode()) + "）");
            reviewAuditRepository.save(audit);
        } catch (Exception e) {
            LOGGER.warn("【审批判态】豁免审计写入失败，不阻断上传 | itemId={} | reason={}",
                    itemId, e.getMessage());
        }
    }
}
