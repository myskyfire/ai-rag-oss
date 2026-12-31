package com.airag.application.item;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.item.dto.CreateKnowledgeItemCommand;
import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.domain.item.service.SafeUrlFetcher;
import com.airag.domain.item.vo.AsyncOperationResultVO;
import com.airag.domain.item.vo.ImportPreviewVO;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.ImportPreviewEntity;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.repository.ImportPreviewRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 导入预览用例。预览阶段不写 item/向量/索引；确认提交时校验 owner/hash/过期后走既有写入链路。
 */
@Component
public class ImportPreviewUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(ImportPreviewUseCase.class);

    private static final int PREVIEW_TTL_MINUTES = 30;

    private final ImportPreviewRepository previewRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final PythonServiceGateway pythonServiceGateway;
    private final KnowledgeItemWriteUseCase knowledgeItemWriteUseCase;
    private final KnowledgeItemDomainService knowledgeItemDomainService;
    private final SafeUrlFetcher safeUrlFetcher = new SafeUrlFetcher();

    public ImportPreviewUseCase(ImportPreviewRepository previewRepository,
                                KnowledgeBaseRepository knowledgeBaseRepository,
                                PythonServiceGateway pythonServiceGateway,
                                KnowledgeItemWriteUseCase knowledgeItemWriteUseCase,
                                KnowledgeItemDomainService knowledgeItemDomainService) {
        this.previewRepository = previewRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.pythonServiceGateway = pythonServiceGateway;
        this.knowledgeItemWriteUseCase = knowledgeItemWriteUseCase;
        this.knowledgeItemDomainService = knowledgeItemDomainService;
    }

    /**
     * 创建预览草稿：文本或 URL 正文；文件通过 base64 字节承载。
     *
     * @return 预览结果（processing 或 ready/blocked，取决于是否同步拿到结果）
     */
    public ImportPreviewVO create(ImportPreviewCommand command) {
        Long userId = requireUserId();
        KnowledgeBaseEntity kb = requireKb(command.getKbId());

        String sourceType = command.getSourceType() == null ? "upload" : command.getSourceType();
        String parseMode = command.getParseMode() == null ? "text" : command.getParseMode();
        String fileName = command.getFileName() == null ? "" : command.getFileName();
        String rawText = command.getRawText();
        byte[] rawBytes = command.getRawBytes();
        String contentType = command.getContentType() == null ? "" : command.getContentType();

        // URL 来源统一走受控抓取，得到文本内容
        String sourceRef = command.getSourceRef();
        if ("url_import".equals(sourceType)) {
            SafeUrlFetcher.FetchedUrl fetched = safeUrlFetcher.fetch(command.getUrl());
            rawText = fetched.textContent();
            contentType = fetched.contentType();
            sourceRef = SafeUrlFetcher.canonicalize(fetched.finalUrl());
            parseMode = "html";
        }

        String contentForHash = rawText != null ? rawText : Base64.getEncoder().encodeToString(rawBytes == null ? new byte[0] : rawBytes);
        String contentHash = DigestUtil.md5Hex(contentForHash.getBytes(java.nio.charset.StandardCharsets.UTF_8));

        ImportPreviewEntity entity = new ImportPreviewEntity();
        entity.setPreviewCode("PV" + IdUtil.fastSimpleUUID().substring(0, 24).toUpperCase());
        entity.setOwnerUserId(userId);
        entity.setKbId(command.getKbId());
        entity.setSourceType(sourceType);
        entity.setSourceRef(sourceRef);
        entity.setFileName(fileName);
        entity.setContentType(contentType);
        entity.setParseMode(parseMode);
        entity.setContentHash(contentHash);
        // 文本/URL 存原文；文件存 base64 字节，供确认提交时重建。
        entity.setRawContent(rawText != null ? rawText
                : (rawBytes != null ? Base64.getEncoder().encodeToString(rawBytes) : null));
        entity.setRawObjectRef(command.getRawObjectRef());
        // config_snapshot_json 是 MySQL JSON 列，非法字符串会直接导致 500；
        // 这里统一规范化：空白或非合法 JSON 一律置 null（列允许 NULL），保证写库安全。
        entity.setConfigSnapshotJson(normalizeJson(command.getConfigSnapshotJson()));
        entity.setStatus("processing");
        entity.setExpiresAt(LocalDateTime.now().plusMinutes(PREVIEW_TTL_MINUTES));
        previewRepository.insert(entity);

        // 调用 Python 预览，结果写回草稿
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("kb_id", String.valueOf(command.getKbId()));
            payload.put("preview_id", String.valueOf(entity.getId()));
            payload.put("parse_mode", parseMode);
            payload.put("file_name", fileName);
            if (rawText != null) {
                payload.put("raw_text", rawText);
            }
            if (rawBytes != null) {
                payload.put("raw_bytes_base64", Base64.getEncoder().encodeToString(rawBytes));
            }
            Map<String, Object> runtimeConfig = parseConfig(command.getConfigSnapshotJson());
            String kbConfigSnapshot = knowledgeBaseRepository.getConfigSnapshot(command.getKbId());
            // 语义分块模型配置来自 KB 级 ext_attrs，与正式入库保持同一解析链路
            JSONObject semanticChunkConfig = knowledgeItemDomainService.resolveSemanticChunkConfig(kbConfigSnapshot);
            if (semanticChunkConfig != null && !semanticChunkConfig.isEmpty()) {
                runtimeConfig.put("semanticChunkConfig", semanticChunkConfig);
            }
            // 音频 ASR 配置同理，保证预览与正式入库使用同一 ASR 模型
            JSONObject asrConfig = knowledgeItemDomainService.resolveAsrConfig(kbConfigSnapshot);
            if (asrConfig != null && !asrConfig.isEmpty()) {
                runtimeConfig.put("asrConfig", asrConfig);
            }
            payload.put("runtime_config", runtimeConfig);

            Map<String, Object> response = pythonServiceGateway.previewImport(payload);
            boolean accepted = Boolean.TRUE.equals(response.get("accepted"));
            Object resultSummary = response.get("result_summary");
            String errorCode = asString(response.get("error_code"));
            String status = accepted ? "ready" : "failed";
            String summaryJson = resultSummary != null ? JSONUtil.toJsonStr(resultSummary) : null;
            String decision = "block";
            if (resultSummary instanceof Map) {
                Object decisionObj = ((Map<?, ?>) resultSummary).get("decision");
                decision = decisionObj == null ? "block" : String.valueOf(decisionObj);
                if ("block".equals(decision)) {
                    status = "blocked";
                }
            }
            String parserName = "block".equals(decision) ? null : command.getParseMode();
            previewRepository.updateResult(entity.getId(), "processing", status,
                    parserName, "v1", summaryJson);
        } catch (Exception e) {
            LOGGER.warn("【导入预览】Python 预览调用失败，草稿标为 failed | previewCode={}", entity.getPreviewCode(), e);
            previewRepository.updateResult(entity.getId(), "processing", "failed", null, null, null);
        }
        return toVO(previewRepository.findById(entity.getId()));
    }

    public ImportPreviewVO get(Long previewId) {
        ImportPreviewEntity entity = requirePreview(previewId);
        requireOwner(entity);
        return toVO(entity);
    }

    /**
     * 确认提交：校验 owner/KB/未过期/未重复/blocked 需管理员 override，然后走既有入库链路。
     */
    public AsyncOperationResultVO commit(Long previewId, ImportPreviewCommitCommand command) {
        ImportPreviewEntity entity = requirePreview(previewId);
        requireOwner(entity);

        if (entity.getExpiresAt() != null && entity.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new BizException(ErrorCodes.UNPROCESSABLE, "预览已过期，请重新预览");
        }
        if (!"ready".equals(entity.getStatus()) && !"warn".equals(entity.getStatus())) {
            if ("blocked".equals(entity.getStatus())) {
                if (!PermissionHelper.isAdmin() || command.getOverrideReason() == null
                        || command.getOverrideReason().isBlank()) {
                    throw new BizException(ErrorCodes.UNPROCESSABLE, "预览被阻断，需管理员授权后提交");
                }
            } else {
                throw new BizException(ErrorCodes.UNPROCESSABLE, "预览尚未就绪，无法提交");
            }
        }
        if (entity.getCommittedAt() != null) {
            throw new BizException(ErrorCodes.CONFLICT, "预览已提交，请勿重复提交");
        }

        CreateKnowledgeItemCommand create = new CreateKnowledgeItemCommand();
        create.setKbId(entity.getKbId());
        create.setItemTitle(command.getItemTitle() != null && !command.getItemTitle().isBlank()
                ? command.getItemTitle() : deriveTitle(entity));
        create.setKnowledgeType(command.getKnowledgeType() == null ? "document" : command.getKnowledgeType());
        create.setDescription(command.getDescription());
        create.setParentId(command.getParentId());
        create.setSourceType(entity.getSourceType());
        create.setSourceRef(entity.getSourceRef());

        AsyncOperationResultVO result;
        if ("upload".equals(entity.getSourceType())) {
            byte[] bytes = Base64.getDecoder().decode(entity.getRawContent());
            create.setFileBytes(bytes);
            create.setFileName(entity.getFileName());
            create.setContentType(entity.getContentType());
            result = knowledgeItemWriteUseCase.createUploadedItem(create);
        } else {
            create.setContent(entity.getRawContent());
            result = knowledgeItemWriteUseCase.createTextItem(create);
        }

        previewRepository.updateStatus(entity.getId(), entity.getStatus(), "committed", LocalDateTime.now());
        LOGGER.info("【导入预览】确认提交完成 | previewId={} | itemId={}", previewId, result.getResourceId());
        return result;
    }

    // ==================== 内部工具 ====================

    private Long requireUserId() {
        Long userId = PermissionHelper.getCurrentUserId();
        if (userId == null) {
            throw new BizException(ErrorCodes.UNAUTHORIZED, "未登录");
        }
        return userId;
    }

    private KnowledgeBaseEntity requireKb(Long kbId) {
        if (kbId == null || !knowledgeBaseRepository.existsById(kbId)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "知识库不存在");
        }
        return knowledgeBaseRepository.findById(kbId);
    }

    private ImportPreviewEntity requirePreview(Long previewId) {
        ImportPreviewEntity entity = previewRepository.findById(previewId);
        if (entity == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "预览不存在");
        }
        return entity;
    }

    private void requireOwner(ImportPreviewEntity entity) {
        Long userId = requireUserId();
        if (!entity.getOwnerUserId().equals(userId) && !PermissionHelper.isAdmin()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "无权访问该预览");
        }
    }

    private Map<String, Object> parseConfig(String configSnapshotJson) {
        if (configSnapshotJson == null || configSnapshotJson.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            return JSONUtil.parseObj(configSnapshotJson);
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    /**
     * 规范化待写入 JSON 列的字符串：null/空白/非法 JSON 一律返回 null。
     * 防止 "[object Object]" 这类前端误传值写库时报 500。
     */
    private String normalizeJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            // 与 parseConfig 保持一致只接受 JSON 对象；"[object Object]" 会被明确拦截
            return JSONUtil.parseObj(json).toString();
        } catch (Exception e) {
            LOGGER.warn("【导入预览】configSnapshotJson 非合法 JSON，已忽略: {}", json);
            return null;
        }
    }

    private String deriveTitle(ImportPreviewEntity entity) {
        if (entity.getFileName() != null && !entity.getFileName().isBlank()) {
            String name = entity.getFileName();
            int dot = name.lastIndexOf('.');
            return dot > 0 ? name.substring(0, dot) : name;
        }
        return "预览导入文档";
    }

    private String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private ImportPreviewVO toVO(ImportPreviewEntity entity) {
        if (entity == null) {
            return null;
        }
        ImportPreviewVO vo = new ImportPreviewVO();
        vo.setId(entity.getId());
        vo.setPreviewCode(entity.getPreviewCode());
        vo.setKbId(entity.getKbId());
        vo.setSourceType(entity.getSourceType());
        vo.setSourceRef(entity.getSourceRef());
        vo.setFileName(entity.getFileName());
        vo.setContentType(entity.getContentType());
        vo.setParseMode(entity.getParseMode());
        vo.setContentHash(entity.getContentHash());
        vo.setParserName(entity.getParserName());
        vo.setParserVersion(entity.getParserVersion());
        vo.setStatus(entity.getStatus());
        vo.setResultSummaryJson(entity.getResultSummaryJson());
        vo.setExpiresAt(entity.getExpiresAt());
        vo.setCommittedAt(entity.getCommittedAt());
        vo.setCreatedAt(entity.getCreatedAt());
        return vo;
    }
}
