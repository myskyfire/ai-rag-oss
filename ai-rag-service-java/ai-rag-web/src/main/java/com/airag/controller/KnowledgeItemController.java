package com.airag.controller;

import com.airag.application.item.KnowledgeItemQueryUseCase;
import com.airag.application.item.KnowledgeItemWriteUseCase;
import com.airag.application.kb.KnowledgeBaseQueryUseCase;
import com.airag.application.retention.RetentionUseCase;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.response.PageVO;
import com.airag.common.trace.TraceIdHolder;
import com.airag.controller.request.CreateKnowledgeItemRequest;
import com.airag.controller.request.CreateTextKnowledgeItemRequest;
import com.airag.controller.request.ReparseKnowledgeItemsRequest;
import com.airag.controller.request.ImportUrlKnowledgeItemRequest;
import com.airag.controller.request.UpdateKnowledgeItemRequest;
import com.airag.domain.item.dto.CreateKnowledgeItemCommand;
import com.airag.domain.item.service.SafeUrlFetcher;
import com.airag.domain.item.dto.UpdateKnowledgeItemCommand;
import com.airag.domain.faq.vo.ItemChunkVO;
import com.airag.domain.item.service.FileSecurityValidator;
import com.airag.domain.item.vo.AsyncOperationResultVO;
import com.airag.domain.item.vo.ChunkRevisionVO;
import com.airag.domain.item.vo.ItemVersionVO;
import com.airag.domain.item.vo.KnowledgeItemDetailVO;
import com.airag.domain.kb.vo.KnowledgeBaseDetailVO;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 知识对象（知识条目）接口。
 *
 * <p>设计依据：{@code RAG接口设计文档（HTTP-MCP）.md} §5.2、{@code RAG异步任务与状态机设计文档.md}</p>
 * <p>提供知识对象的 CRUD、文件上传、分块查询等对调用方开放的 HTTP 接口。</p>
 *
 * @author Copilot
 * @since 2026-06-23
 */
@RestController
@RequestMapping("/rag/items")
public class KnowledgeItemController {

    private static final Logger LOGGER = LoggerFactory.getLogger(KnowledgeItemController.class);

    private final KnowledgeItemWriteUseCase knowledgeItemWriteUseCase;
    private final KnowledgeItemQueryUseCase knowledgeItemQueryUseCase;
    private final KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase;
    private final FileSecurityValidator fileSecurityValidator;
    private final RetentionUseCase retentionUseCase;
    private final SafeUrlFetcher safeUrlFetcher = new SafeUrlFetcher();

    public KnowledgeItemController(
        KnowledgeItemWriteUseCase knowledgeItemWriteUseCase,
        KnowledgeItemQueryUseCase knowledgeItemQueryUseCase,
        KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase,
        FileSecurityValidator fileSecurityValidator,
        RetentionUseCase retentionUseCase
    ) {
        this.knowledgeItemWriteUseCase = knowledgeItemWriteUseCase;
        this.knowledgeItemQueryUseCase = knowledgeItemQueryUseCase;
        this.knowledgeBaseQueryUseCase = knowledgeBaseQueryUseCase;
        this.fileSecurityValidator = fileSecurityValidator;
        this.retentionUseCase = retentionUseCase;
    }

    /** 单文件最大大小：50 MB */
    private static final long MAX_FILE_SIZE_BYTES = 50L * 1024 * 1024;

    /**
     * 上传前置重复预检（方案乙）：前端算文件 MD5 后调用，只传 hash 不传文件。
     * 命中返回 duplicate=true 及既有条目信息，前端可直接拦截，省去文件传输。
     * 真正的幂等仍由上传入口二次校验，本接口仅为体验优化，不作为安全边界。
     */
    @PostMapping("/check-duplicate")
    public ApiResponse<Map<String, Object>> checkDuplicate(
            @RequestParam("kbId") Long kbId,
            @RequestParam("md5") String md5) {
        return ApiResponse.success(knowledgeItemWriteUseCase.checkDuplicate(kbId, md5),
                TraceIdHolder.getOrCreate());
    }

    /**
     * 创建知识对象（上传文件）
     *
     * @param request 创建请求（表单参数）
     * @param file    上传文件
     * @return 异步操作结果
     */
    @PostMapping(consumes = "multipart/form-data")
    public ApiResponse<AsyncOperationResultVO> create(
        @Valid @ModelAttribute CreateKnowledgeItemRequest request,
        @RequestParam("file") MultipartFile file
    ) {
        LOGGER.info("【知识条目】上传文件 | kbId={} | kbCode={} | fileName={} | fileSize={} | knowledgeType={}",
                request.getKbId(), request.getKbCode(),
                file != null ? file.getOriginalFilename() : "null",
                file != null ? file.getSize() : 0,
                request.getKnowledgeType());
        if (file != null && file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new BizException(ErrorCodes.FILE_TOO_LARGE,
                String.format("File size %d MB exceeds limit %d MB", file.getSize() / 1024 / 1024, MAX_FILE_SIZE_BYTES / 1024 / 1024));
        }
        if (file != null && !file.isEmpty()) {
            try {
                fileSecurityValidator.validate(file.getOriginalFilename(), file.getContentType(), file.getBytes());
            } catch (IOException e) {
                throw new BizException(ErrorCodes.SYSTEM_EXECUTION_ERROR, "Read upload file failed");
            }
        }
        resolveKbId(request);
        return ApiResponse.success(knowledgeItemWriteUseCase.createUploadedItem(toCommand(request, file)), TraceIdHolder.getOrCreate());
    }

    /**
     * 创建知识对象（文本录入 / API 推送）
     *
     * @param request JSON 请求体
     * @return 异步操作结果
     */
    @PostMapping(consumes = "application/json")
    public ApiResponse<AsyncOperationResultVO> createText(
        @Valid @RequestBody CreateTextKnowledgeItemRequest request
    ) {
        LOGGER.info("【知识条目】创建文本条目 | kbId={} | kbCode={} | itemTitle={} | knowledgeType={}",
                request.getKbId(), request.getKbCode(), request.getItemTitle(), request.getKnowledgeType());
        resolveKbId(request);
        return ApiResponse.success(knowledgeItemWriteUseCase.createTextItem(request.toCommand()), TraceIdHolder.getOrCreate());
    }

    /**
     * 从一个公开 HTTP/HTTPS URL 下载并导入。抓取在服务端进行，且在每次重定向时复检 SSRF 策略。
     */
    @PostMapping(path = "/import-url", consumes = "application/json")
    public ApiResponse<AsyncOperationResultVO> importUrl(
        @Valid @RequestBody ImportUrlKnowledgeItemRequest request
    ) {
        SafeUrlFetcher.FetchedUrl fetched = safeUrlFetcher.fetch(request.getUrl());
        CreateKnowledgeItemCommand command = new CreateKnowledgeItemCommand();
        command.setKbId(request.getKbId());
        command.setItemTitle(request.getItemTitle() == null || request.getItemTitle().isBlank()
            ? deriveUrlTitle(fetched.finalUrl()) : request.getItemTitle());
        command.setKnowledgeType(request.getKnowledgeType());
        command.setDescription(request.getDescription());
        command.setParentId(request.getParentId());
        command.setSourceType("url_import");
        command.setSourceRef(SafeUrlFetcher.canonicalize(fetched.finalUrl()));
        command.setContent(fetched.textContent());
        return ApiResponse.success(knowledgeItemWriteUseCase.createTextItem(command), TraceIdHolder.getOrCreate());
    }

    private static String deriveUrlTitle(java.net.URI uri) {
        String path = uri.getPath() == null ? "" : uri.getPath();
        String candidate = path.substring(path.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._-]", "_");
        return candidate.isBlank() ? uri.getHost() : candidate.substring(0, Math.min(candidate.length(), 120));
    }

    /**
     * 查询知识对象详情
     *
     * @param itemId 知识对象 ID
     * @return 详情
     */
    @GetMapping("/{itemId}")
    public ApiResponse<KnowledgeItemDetailVO> get(@PathVariable("itemId") Long itemId) {
        return ApiResponse.success(knowledgeItemQueryUseCase.get(itemId), TraceIdHolder.getOrCreate());
    }

    /**
     * 查询知识对象列表（支持多条件筛选分页，G-6）
     *
     * @param kbId            知识库 ID（可选）
     * @param knowledgeType   知识类型（可选）
     * @param sourceType      来源类型（可选）
     * @param status          状态（可选）
     * @param visibilityScope 可见范围（可选）
     * @param parentId        父目录 ID（可选）
     * @param keyword         标题关键字（可选）
     * @param pageNo          页码，默认 1
     * @param pageSize        每页条数，默认 20
     * @return 分页知识对象列表
     */
    @GetMapping
    public ApiResponse<PageVO<KnowledgeItemDetailVO>> list(
        @RequestParam(value = "kbId", required = false) Long kbId,
        @RequestParam(value = "knowledgeType", required = false) String knowledgeType,
        @RequestParam(value = "sourceType", required = false) String sourceType,
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "visibilityScope", required = false) String visibilityScope,
        @RequestParam(value = "parentId", required = false) Long parentId,
        @RequestParam(value = "keyword", required = false) String keyword,
        @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
        @RequestParam(value = "pageSize", required = false, defaultValue = "20") Integer pageSize
    ) {
        return ApiResponse.success(
            knowledgeItemQueryUseCase.listPage(
                kbId, knowledgeType, sourceType, status, visibilityScope, parentId, keyword, pageNo, pageSize),
            TraceIdHolder.getOrCreate());
    }

    /**
     * 更新知识对象元数据/文本内容
     *
     * @param itemId  知识对象 ID
     * @param request 更新请求
     * @return 更新后的详情
     */
    @PutMapping(path = "/{itemId}", consumes = "application/json")
    public ApiResponse<KnowledgeItemDetailVO> update(
        @PathVariable("itemId") Long itemId,
        @RequestBody UpdateKnowledgeItemRequest request
    ) {
        return ApiResponse.success(knowledgeItemWriteUseCase.updateItem(itemId, request.toCommand()), TraceIdHolder.getOrCreate());
    }

    /**
     * 更新知识对象（替换文件）
     *
     * @param itemId 知识对象 ID
     * @param file   新文件
     * @return 更新后的详情
     */
    @PutMapping(path = "/{itemId}", consumes = "multipart/form-data")
    public ApiResponse<KnowledgeItemDetailVO> updateFile(
        @PathVariable("itemId") Long itemId,
        @RequestParam("file") MultipartFile file,
        @RequestParam(value = "effectiveAt", required = false) String effectiveAt
    ) {
        if (file != null && file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new BizException(ErrorCodes.FILE_TOO_LARGE,
                String.format("File size %d MB exceeds limit %d MB", file.getSize() / 1024 / 1024, MAX_FILE_SIZE_BYTES / 1024 / 1024));
        }
        if (file != null && !file.isEmpty()) {
            try {
                fileSecurityValidator.validate(file.getOriginalFilename(), file.getContentType(), file.getBytes());
            } catch (IOException e) {
                throw new BizException(ErrorCodes.SYSTEM_EXECUTION_ERROR, "Read upload file failed");
            }
        }
        UpdateKnowledgeItemCommand cmd = new UpdateKnowledgeItemCommand();
        cmd.setFileName(file.getOriginalFilename());
        cmd.setContentType(file.getContentType());
        cmd.setEffectiveAt(effectiveAt);
        try {
            cmd.setFileBytes(file.getBytes());
        } catch (IOException exception) {
            throw new BizException(ErrorCodes.SYSTEM_EXECUTION_ERROR, "Read upload file failed");
        }
        return ApiResponse.success(knowledgeItemWriteUseCase.updateItem(itemId, cmd), TraceIdHolder.getOrCreate());
    }

    /**
     * 删除知识对象（逻辑删除）。
     *
     * @param itemId 知识对象 ID
     * @return 空响应
     */
    @DeleteMapping("/{itemId}")
    public ApiResponse<Void> delete(@PathVariable("itemId") Long itemId) {
        LOGGER.info("【知识条目】删除条目 | itemId={}", itemId);
        knowledgeItemWriteUseCase.deleteItem(itemId);
        LOGGER.info("【知识条目】条目已删除 | itemId={}", itemId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /**
     * 触发知识对象重建索引。
     *
     * @param itemId 知识对象 ID
     * @return 异步操作结果
     */
    @PostMapping("/{itemId}/reindex")
    public ApiResponse<AsyncOperationResultVO> reindex(@PathVariable("itemId") Long itemId) {
        LOGGER.info("【知识条目】触发重建索引 | itemId={}", itemId);
        return ApiResponse.success(knowledgeItemWriteUseCase.reindex(itemId), TraceIdHolder.getOrCreate());
    }

    /**
     * 归档条目（能力 3）：移出默认检索范围，数据和索引都保留。
     *
     * <p>手动归档不受 {@code rag.retention.enabled} 限制——那是自动策略的开关，
     * 手动操作是用户的显式意图。</p>
     *
     * @param itemId 知识对象 ID
     * @return 是否发生状态变更
     */
    @PostMapping("/{itemId}/archive")
    public ApiResponse<Map<String, Object>> archive(@PathVariable("itemId") Long itemId) {
        LOGGER.info("【知识条目】归档条目 | itemId={}", itemId);
        boolean changed = retentionUseCase.archiveItem(itemId);
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("itemId", itemId);
        result.put("lifecycleState", changed ? "archived" : "unchanged");
        result.put("changed", changed);
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /**
     * 恢复归档条目（能力 3）：重新进入默认检索范围，<b>无需重建索引</b>。
     *
     * @param itemId 知识对象 ID
     * @return 是否发生状态变更
     */
    @PostMapping("/{itemId}/restore")
    public ApiResponse<Map<String, Object>> restore(@PathVariable("itemId") Long itemId) {
        LOGGER.info("【知识条目】恢复归档条目 | itemId={}", itemId);
        boolean changed = retentionUseCase.restoreItem(itemId);
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("itemId", itemId);
        result.put("lifecycleState", changed ? "active" : "unchanged");
        result.put("changed", changed);
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /**
     * 查询知识对象版本历史。
     *
     * @param itemId 知识对象 ID
     * @return 版本列表
     */
    @GetMapping("/{itemId}/versions")
    public ApiResponse<List<ItemVersionVO>> listVersions(@PathVariable("itemId") Long itemId) {
        return ApiResponse.success(knowledgeItemWriteUseCase.listVersions(itemId), TraceIdHolder.getOrCreate());
    }

    /**
     * 回滚知识对象到指定版本。
     *
     * @param itemId  知识对象 ID
     * @param payload 请求体，包含 versionNo 字段
     * @return 异步操作结果
     */
    /**
     * 取消尚未到点的版本排期（作者/管理员）。
     */
    @PostMapping("/{itemId}/versions/{versionNo}/cancel-schedule")
    public ApiResponse<Boolean> cancelSchedule(
        @PathVariable("itemId") Long itemId,
        @PathVariable("versionNo") String versionNo
    ) {
        return ApiResponse.success(
                knowledgeItemWriteUseCase.cancelSchedule(itemId, versionNo), TraceIdHolder.getOrCreate());
    }

    @PostMapping("/{itemId}/rollback")
    public ApiResponse<AsyncOperationResultVO> rollback(
        @PathVariable("itemId") Long itemId,
        @RequestBody Map<String, String> payload
    ) {
        String versionNo = payload.get("versionNo");
        LOGGER.info("【知识条目】回滚版本 | itemId={} | versionNo={}", itemId, versionNo);
        if (versionNo == null || versionNo.isEmpty()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "versionNo is required");
        }
        return ApiResponse.success(knowledgeItemWriteUseCase.rollback(itemId, versionNo), TraceIdHolder.getOrCreate());
    }

    /**
     * 查询知识对象的分块列表（分页）。
     */
    @GetMapping("/{itemId}/chunks")
    public ApiResponse<PageVO<ItemChunkVO>> listChunks(
        @PathVariable("itemId") Long itemId,
        @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
        @RequestParam(value = "pageSize", required = false, defaultValue = "200") Integer pageSize
    ) {
        return ApiResponse.success(knowledgeItemQueryUseCase.listChunks(itemId, pageNo, pageSize), TraceIdHolder.getOrCreate());
    }

    /**
     * 编辑切片文本（G-14 补充）。
     */
    @PutMapping("/{itemId}/chunks/{chunkId}")
    public ApiResponse<AsyncOperationResultVO> updateChunk(
        @PathVariable("itemId") Long itemId,
        @PathVariable("chunkId") Long chunkId,
        @RequestBody Map<String, String> body
    ) {
        String chunkText = body.get("chunkText");
        LOGGER.info("【知识条目】编辑切片 | itemId={} | chunkId={} | textLen={}", itemId, chunkId,
                chunkText != null ? chunkText.length() : 0);
        if (chunkText == null || chunkText.isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "chunkText must not be blank");
        }
        return ApiResponse.success(knowledgeItemWriteUseCase.updateChunk(itemId, chunkId, chunkText), TraceIdHolder.getOrCreate());
    }

    /**
     * 删除单条切片（G-14 补充）。
     */
    @DeleteMapping("/{itemId}/chunks/{chunkId}")
    public ApiResponse<AsyncOperationResultVO> deleteChunk(
        @PathVariable("itemId") Long itemId,
        @PathVariable("chunkId") Long chunkId
    ) {
        LOGGER.info("【知识条目】删除切片 | itemId={} | chunkId={}", itemId, chunkId);
        return ApiResponse.success(knowledgeItemWriteUseCase.deleteChunk(itemId, chunkId), TraceIdHolder.getOrCreate());
    }

    /**
     * 查询分块历史修订快照。
     */
    @GetMapping("/{itemId}/chunks/{chunkId}/revisions")
    public ApiResponse<List<ChunkRevisionVO>> listChunkRevisions(
        @PathVariable("itemId") Long itemId,
        @PathVariable("chunkId") Long chunkId
    ) {
        return ApiResponse.success(knowledgeItemWriteUseCase.listChunkRevisions(itemId, chunkId), TraceIdHolder.getOrCreate());
    }

    /**
     * 回滚分块到指定快照。
     */
    @PostMapping("/{itemId}/chunks/{chunkId}/rollback/{revisionId}")
    public ApiResponse<AsyncOperationResultVO> rollbackChunk(
        @PathVariable("itemId") Long itemId,
        @PathVariable("chunkId") Long chunkId,
        @PathVariable("revisionId") Long revisionId
    ) {
        LOGGER.info("【知识条目】回滚切片 | itemId={} | chunkId={} | revisionId={}", itemId, chunkId, revisionId);
        return ApiResponse.success(knowledgeItemWriteUseCase.rollbackChunk(itemId, chunkId, revisionId), TraceIdHolder.getOrCreate());
    }

    /**
     * 批量重解析知识库（策略/模型升级后回填）。
     *
     * @param request 请求体，包含 kbId（必填）和 itemIds（可选白名单）
     * @return {total, submitted, skipped}
     */
    @PostMapping("/reparse")
    public ApiResponse<Map<String, Object>> reparseByKb(@RequestBody ReparseKnowledgeItemsRequest request) {
        if (request == null || request.getKbId() == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "kbId is required");
        }
        LOGGER.info("【知识条目】批量重解析 | kbId={} | itemIds={}", request.getKbId(), request.getItemIds());
        return ApiResponse.success(knowledgeItemWriteUseCase.reparseByKb(request.getKbId(), request.getItemIds()), TraceIdHolder.getOrCreate());
    }

    /**
     * 获取源文件文本内容（页面内预览）。
     */
    @GetMapping("/{itemId}/raw-content")
    public ApiResponse<Map<String, Object>> getRawContent(@PathVariable("itemId") Long itemId) {
        return ApiResponse.success(knowledgeItemQueryUseCase.getRawContent(itemId), TraceIdHolder.getOrCreate());
    }

    /**
     * 获取指定版本的源文件原始文本内容（用于版本间 diff 对比）。
     *
     * @param itemId    知识对象 ID
     * @param versionNo 版本号
     * @return 原始文本内容
     */
    @GetMapping("/{itemId}/versions/{versionNo}/raw-content")
    public ApiResponse<Map<String, Object>> getVersionRawContent(
        @PathVariable("itemId") Long itemId,
        @PathVariable("versionNo") String versionNo
    ) {
        return ApiResponse.success(
                knowledgeItemQueryUseCase.getVersionRawContent(itemId, versionNo), TraceIdHolder.getOrCreate());
    }

    /**
     * 创建知识库内文件夹。
     *
     * @param body 请求体，含 kbId/kbCode（kbCode 优先）、name、parentId
     * @return 创建的文件夹详情
     */
    @PostMapping("/folders")
    public ApiResponse<KnowledgeItemDetailVO> createFolder(@RequestBody Map<String, Object> body) {
        Long kbId = resolveKbId(body);
        String name = (String) body.get("name");
        Long parentId = toLong(body.get("parentId"));
        LOGGER.info("【知识条目】创建文件夹 | kbId={} | name={} | parentId={}", kbId, name, parentId);
        if (kbId == null || name == null || name.isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "kbId/kbCode and name are required");
        }
        return ApiResponse.success(knowledgeItemWriteUseCase.createFolder(kbId, name.trim(), parentId), TraceIdHolder.getOrCreate());
    }

    /**
     * 获取知识对象的层级路径（面包屑）。
     *
     * @param itemId 知识对象 ID
     * @return 从根到父级的路径节点列表
     */
    @GetMapping("/{itemId}/paths")
    public ApiResponse<List<KnowledgeItemDetailVO>> getPaths(@PathVariable("itemId") Long itemId) {
        return ApiResponse.success(knowledgeItemQueryUseCase.getPathChain(itemId), TraceIdHolder.getOrCreate());
    }

    /**
     * kbCode → kbId 解析（CreateKnowledgeItemRequest 版本）。
     * kbCode 优先，若传入则通过知识库编码反查 kbId 并设置到 request 中。
     */
    private void resolveKbId(CreateKnowledgeItemRequest request) {
        String kbCode = request.getKbCode();
        if (kbCode != null && !kbCode.isBlank()) {
            KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.getByCode(kbCode);
            request.setKbId(kb.getId());
        } else if (request.getKbId() == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "kbId or kbCode is required");
        }
    }

    /**
     * kbCode → kbId 解析（CreateTextKnowledgeItemRequest 版本）。
     */
    private void resolveKbId(CreateTextKnowledgeItemRequest request) {
        String kbCode = request.getKbCode();
        if (kbCode != null && !kbCode.isBlank()) {
            KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.getByCode(kbCode);
            request.setKbId(kb.getId());
        } else if (request.getKbId() == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "kbId or kbCode is required");
        }
    }

    /**
     * kbCode → kbId 解析（Map 版本，用于 createFolder）。
     */
    private Long resolveKbId(Map<String, Object> body) {
        Object kbCodeObj = body.get("kbCode");
        if (kbCodeObj instanceof String && !((String) kbCodeObj).isBlank()) {
            KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.getByCode((String) kbCodeObj);
            return kb.getId();
        }
        return toLong(body.get("kbId"));
    }

    private static Long toLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value instanceof String) {
            try {
                return Long.parseLong(((String) value).trim());
            } catch (NumberFormatException ignore) {
            }
        }
        return null;
    }

    private CreateKnowledgeItemCommand toCommand(CreateKnowledgeItemRequest request, MultipartFile file) {
        CreateKnowledgeItemCommand command = new CreateKnowledgeItemCommand();
        command.setKbId(request.getKbId());
        command.setItemTitle(request.getItemTitle());
        command.setKnowledgeType(request.getKnowledgeType());
        command.setSourceType(request.getSourceType());
        command.setDescription(request.getDescription());
        command.setPresetTemplate(request.getPresetTemplate());
        command.setPresetOverrides(request.getPresetOverrides());
        command.setParentId(request.getParentId());
        command.setDecayModel(request.getDecayModel());
        command.setDecayHalfLifeDays(request.getDecayHalfLifeDays());
        command.setInitialConfidence(request.getInitialConfidence());
        command.setStaleThreshold(request.getStaleThreshold());
        command.setSourceRef(request.getSourceRef());
        command.setFileName(file.getOriginalFilename());
        command.setContentType(file.getContentType());
        try {
            command.setFileBytes(file.getBytes());
        } catch (IOException exception) {
            throw new BizException(ErrorCodes.SYSTEM_EXECUTION_ERROR, "Read upload file failed");
        }
        return command;
    }

    /** 移动知识对象到目标文件夹 */
    @PutMapping("/{itemId}/move")
    public ApiResponse<Void> moveItem(@PathVariable Long itemId, @RequestBody Map<String, Long> body) {
        Long targetParentId = body.get("parentId");
        LOGGER.info("【知识条目】移动条目 | itemId={} | targetParentId={}", itemId, targetParentId);
        knowledgeItemWriteUseCase.moveItem(itemId, targetParentId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 重命名知识对象 */
    @PutMapping("/{itemId}/rename")
    public ApiResponse<Void> renameItem(@PathVariable Long itemId, @RequestBody Map<String, String> body) {
        String newName = body.get("itemTitle");
        LOGGER.info("【知识条目】重命名条目 | itemId={} | newName={}", itemId, newName);
        knowledgeItemWriteUseCase.renameItem(itemId, newName);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }
}
