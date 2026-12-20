package com.airag.controller;

import com.airag.application.kb.KnowledgeBaseQueryUseCase;
import com.airag.application.kb.KnowledgeBaseWriteUseCase;
import com.airag.application.relationship.RelationshipSourceUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.response.PageVO;
import com.airag.common.trace.TraceIdHolder;
import com.airag.controller.request.AddKbMemberRequest;
import com.airag.controller.request.CreateKnowledgeBaseRequest;
import com.airag.controller.request.UpdateKnowledgeBaseRequest;
import com.airag.domain.kb.vo.KbConfigVO;
import com.airag.domain.kb.vo.KbMemberVO;
import com.airag.domain.kb.vo.KnowledgeBaseDetailVO;
import com.airag.domain.kb.vo.KnowledgeBaseSummaryVO;
import com.airag.domain.permission.service.PermissionCheckService;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.gateway.RelationshipSyncRunContext;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识库 CRUD 与配置接口。
 *
 * <p>设计依据：{@code RAG接口设计文档（HTTP-MCP）.md} §5.1、{@code RAG知识库表结构详细设计.md} §kb_knowledge_base</p>
 * <p>提供知识库的创建、编辑、删除、查询、成员管理以及模型/分块等配置。</p>
 *
 * @author Copilot
 * @since 2026-06-23
 */
@RestController
@RequestMapping("/rag/kbs")
public class KnowledgeBaseController {

    private static final Logger LOGGER = LoggerFactory.getLogger(KnowledgeBaseController.class);

    private final KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase;
    private final KnowledgeBaseWriteUseCase knowledgeBaseWriteUseCase;
    private final PermissionCheckService permissionCheckService;
    private final PythonServiceGateway pythonServiceGateway;
    private final RelationshipSourceUseCase relationshipSourceUseCase;

    public KnowledgeBaseController(
        KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase,
        KnowledgeBaseWriteUseCase knowledgeBaseWriteUseCase,
        PermissionCheckService permissionCheckService,
        PythonServiceGateway pythonServiceGateway,
        RelationshipSourceUseCase relationshipSourceUseCase
    ) {
        this.knowledgeBaseQueryUseCase = knowledgeBaseQueryUseCase;
        this.knowledgeBaseWriteUseCase = knowledgeBaseWriteUseCase;
        this.permissionCheckService = permissionCheckService;
        this.pythonServiceGateway = pythonServiceGateway;
        this.relationshipSourceUseCase = relationshipSourceUseCase;
    }

    /**
     * 查询知识库列表（支持筛选分页，G-5）。
     *
     * @param teamId   团队 ID（可选）
     * @param status   状态（可选）
     * @param keyword  名称关键字（可选）
     * @param pageNo   页码，默认 1
     * @param pageSize 每页条数，默认 20
     * @return 分页知识库摘要列表
     */
    @GetMapping
    public ApiResponse<PageVO<KnowledgeBaseSummaryVO>> list(
        @RequestParam(value = "teamId", required = false) Long teamId,
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "keyword", required = false) String keyword,
        @RequestParam(value = "parentId", required = false) Long parentId,
        @RequestParam(value = "kbType", required = false) String kbType,
        @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
        @RequestParam(value = "pageSize", required = false, defaultValue = "20") Integer pageSize
    ) {
        LOGGER.info("【知识库】查询知识库列表 | teamId={} | status={} | keyword={} | parentId={} | kbType={} | pageNo={} | pageSize={}",
                teamId, status, keyword, parentId, kbType, pageNo, pageSize);
        // 权限控制：admin 不限制，普通用户只能看自己有权限的知识库
        Long effectiveTeamId;
        Long effectiveUserId;
        if (PermissionHelper.isAdmin()) {
            effectiveTeamId = teamId;
            effectiveUserId = null;
        } else {
            effectiveTeamId = PermissionHelper.getCurrentUserTeamId();
            effectiveUserId = PermissionHelper.getCurrentUserId();
            if (effectiveTeamId == null) {
                return ApiResponse.success(PageVO.of(pageNo != null ? pageNo : 1, pageSize != null ? pageSize : 20, 0L, Collections.emptyList()), TraceIdHolder.getOrCreate());
            }
        }
        return ApiResponse.success(
            knowledgeBaseQueryUseCase.listPage(effectiveTeamId, effectiveUserId, status, keyword, parentId, kbType, pageNo, pageSize),
            TraceIdHolder.getOrCreate());
    }

    /**
     * 创建知识库文件夹。
     *
     * @param body 请求体，含 kbCode（必填）、name、parentId
     * @return 创建的文件夹详情
     */
    @PostMapping("/folders")
    public ApiResponse<KnowledgeBaseDetailVO> createFolder(@RequestBody Map<String, Object> body) {
        String kbCode = (String) body.get("kbCode");
        String name = (String) body.get("name");
        Long parentId = toLong(body.get("parentId"));
        LOGGER.info("【知识库】创建文件夹 | kbCode={} | name={} | parentId={}", kbCode, name, parentId);
        if (kbCode == null || kbCode.isBlank()) {
            throw new com.airag.common.exception.BizException(
                    com.airag.common.constant.ErrorCodes.BAD_REQUEST, "kbCode is required");
        }
        if (name == null || name.isBlank()) {
            throw new com.airag.common.exception.BizException(
                    com.airag.common.constant.ErrorCodes.BAD_REQUEST, "name is required");
        }
        KnowledgeBaseDetailVO result = knowledgeBaseWriteUseCase.createFolder(kbCode.trim(), name.trim(), parentId);
        LOGGER.info("【知识库】文件夹已创建 | kbCode={} | name={} | folderId={}", kbCode, name, result.getId());
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /**
     * 获取知识库层级路径（面包屑）。
     *
     * @param kbId 知识库 ID
     * @return 从根到父级的路径节点列表
     */
    @GetMapping("/{kbId}/paths")
    public ApiResponse<List<KnowledgeBaseDetailVO>> getPaths(@PathVariable("kbId") Long kbId) {
        return ApiResponse.success(knowledgeBaseQueryUseCase.getPathChain(kbId), TraceIdHolder.getOrCreate());
    }

    /**
     * 获取知识库层级路径（面包屑，按 code）。
     *
     * @param code 知识库编码
     * @return 从根到父级的路径节点列表
     */
    @GetMapping("/by-code/{code}/paths")
    public ApiResponse<List<KnowledgeBaseDetailVO>> getPathsByCode(@PathVariable("code") String code) {
        KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.getByCode(code);
        return ApiResponse.success(knowledgeBaseQueryUseCase.getPathChain(kb.getId()), TraceIdHolder.getOrCreate());
    }

    /**
     * 创建知识库。
     *
     * @param request 创建请求
     * @return 新建的知识库详情
     */
    @PostMapping
    public ApiResponse<KnowledgeBaseDetailVO> create(@Valid @RequestBody CreateKnowledgeBaseRequest request) {
        LOGGER.info("【知识库】创建知识库 | kbName={} | kbType={} | teamId={}", request.getKbName(), request.getKbType(), request.getTeamId());
        KnowledgeBaseDetailVO result = knowledgeBaseWriteUseCase.create(request.toCommand());
        LOGGER.info("【知识库】知识库已创建 | kbId={} | kbName={}", result.getId(), result.getKbName());
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /**
     * 查询知识库详情。
     *
     * @param kbId 知识库 ID
     * @return 详情
     */
    @GetMapping("/{kbId}")
    public ApiResponse<KnowledgeBaseDetailVO> get(@PathVariable("kbId") Long kbId) {
        KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.get(kbId);
        // 权限检查：验证当前用户是否有权访问此知识库
        permissionCheckService.requireAccess(
            "kb",
            kb.getId(),
            kb.getVisibilityScope(),
            kb.getTeamId(),
            kb.getOwnerId()
        );
        return ApiResponse.success(kb, TraceIdHolder.getOrCreate());
    }

    /**
     * 查询知识库详情（按 code，V2.2 推荐）。
     *
     * @param code 知识库编码（全局唯一）
     * @return 详情
     */
    @GetMapping("/by-code/{code}")
    public ApiResponse<KnowledgeBaseDetailVO> getByCode(@PathVariable("code") String code) {
        KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.getByCode(code);
        // 权限检查：验证当前用户是否有权访问此知识库
        permissionCheckService.requireAccess(
            "kb",
            kb.getId(),
            kb.getVisibilityScope(),
            kb.getTeamId(),
            kb.getOwnerId()
        );
        return ApiResponse.success(kb, TraceIdHolder.getOrCreate());
    }

    /**
     * 更新知识库。
     *
     * @param kbId    知识库 ID
     * @param request 更新请求
     * @return 更新后的详情
     */
    @PutMapping("/{kbId}")
    public ApiResponse<KnowledgeBaseDetailVO> update(
        @PathVariable("kbId") Long kbId,
        @Valid @RequestBody UpdateKnowledgeBaseRequest request
    ) {
        LOGGER.info("【知识库】更新知识库 | kbId={}", kbId);
        KnowledgeBaseDetailVO result = knowledgeBaseWriteUseCase.update(kbId, request.toCommand());
        LOGGER.info("【知识库】知识库已更新 | kbId={} | kbName={}", kbId, result.getKbName());
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /**
     * 更新知识库（按 code）。
     */
    @PutMapping("/by-code/{code}")
    public ApiResponse<KnowledgeBaseDetailVO> updateByCode(
        @PathVariable("code") String code,
        @Valid @RequestBody UpdateKnowledgeBaseRequest request
    ) {
        KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.getByCode(code);
        return ApiResponse.success(knowledgeBaseWriteUseCase.update(kb.getId(), request.toCommand()), TraceIdHolder.getOrCreate());
    }

    /**
     * 删除知识库（逻辑删除）。
     *
     * @param kbId 知识库 ID
     * @return 操作结果
     */
    @DeleteMapping("/{kbId}")
    public ApiResponse<Void> delete(@PathVariable("kbId") Long kbId) {
        LOGGER.info("【知识库】删除知识库 | kbId={}", kbId);
        knowledgeBaseWriteUseCase.delete(kbId);
        LOGGER.info("【知识库】知识库已删除 | kbId={}", kbId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /**
     * 删除知识库（按 code）。
     */
    @DeleteMapping("/by-code/{code}")
    public ApiResponse<Void> deleteByCode(@PathVariable("code") String code) {
        LOGGER.info("【知识库】删除知识库（按code） | code={}", code);
        KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.getByCode(code);
        knowledgeBaseWriteUseCase.delete(kb.getId());
        LOGGER.info("【知识库】知识库已删除（按code） | code={} | kbId={}", code, kb.getId());
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /**
     * 查询知识库配置。
     *
     * @param kbId 知识库 ID
     * @return 配置 VO
     */
    @GetMapping("/{kbId}/config")
    public ApiResponse<KbConfigVO> getConfig(@PathVariable("kbId") Long kbId) {
        KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.get(kbId);
        // 权限检查：配置含模型等敏感信息，与详情接口保持一致校验访问权
        permissionCheckService.requireAccess(
            "kb", kb.getId(), kb.getVisibilityScope(), kb.getTeamId(), kb.getOwnerId());
        return ApiResponse.success(knowledgeBaseQueryUseCase.getConfig(kbId), TraceIdHolder.getOrCreate());
    }

    /**
     * 查询知识库配置（按 code）。
     */
    @GetMapping("/by-code/{code}/config")
    public ApiResponse<KbConfigVO> getConfigByCode(@PathVariable("code") String code) {
        KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.getByCode(code);
        // 权限检查：与详情接口保持一致
        permissionCheckService.requireAccess(
            "kb", kb.getId(), kb.getVisibilityScope(), kb.getTeamId(), kb.getOwnerId());
        return ApiResponse.success(knowledgeBaseQueryUseCase.getConfig(kb.getId()), TraceIdHolder.getOrCreate());
    }

    /**
     * 更新知识库配置。
     *
     * @param kbId   知识库 ID
     * @param config 配置请求体
     * @return 更新后的配置
     */
    @PutMapping("/{kbId}/config")
    public ApiResponse<KbConfigVO> updateConfig(
        @PathVariable("kbId") Long kbId,
        @RequestBody KbConfigVO config
    ) {
        LOGGER.info("【知识库】更新知识库配置 | kbId={}", kbId);
        return ApiResponse.success(knowledgeBaseWriteUseCase.updateConfig(kbId, config), TraceIdHolder.getOrCreate());
    }

    /**
     * 更新知识库配置（按 code）。
     */
    @PutMapping("/by-code/{code}/config")
    public ApiResponse<KbConfigVO> updateConfigByCode(
        @PathVariable("code") String code,
        @RequestBody KbConfigVO config
    ) {
        KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.getByCode(code);
        return ApiResponse.success(knowledgeBaseWriteUseCase.updateConfig(kb.getId(), config), TraceIdHolder.getOrCreate());
    }

    /**
     * 分块预览接口（按 code）。
     */
    @PostMapping("/by-code/{code}/preview-chunks")
    public ApiResponse<Map<String, Object>> previewChunksByCode(
        @PathVariable("code") String code,
        @RequestBody Map<String, Object> payload
    ) {
        KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.getByCode(code);
        return previewChunksInternal(kb.getId(), payload);
    }

    /**
     * 查询知识库成员列表。
     *
     * @param kbId 知识库 ID
     * @return 成员列表
     */
    @GetMapping("/{kbId}/members")
    public ApiResponse<List<KbMemberVO>> listMembers(@PathVariable("kbId") Long kbId) {
        KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.get(kbId);
        // 权限检查：成员列表含成员身份信息，与详情接口保持一致校验访问权
        permissionCheckService.requireAccess(
            "kb", kb.getId(), kb.getVisibilityScope(), kb.getTeamId(), kb.getOwnerId());
        return ApiResponse.success(knowledgeBaseQueryUseCase.listMembers(kbId), TraceIdHolder.getOrCreate());
    }

    /**
     * 添加知识库成员。
     *
     * @param kbId    知识库 ID
     * @param request 添加成员请求
     * @return 新增的成员信息
     */
    @PostMapping("/{kbId}/members")
    public ApiResponse<KbMemberVO> addMember(
        @PathVariable("kbId") Long kbId,
        @Valid @RequestBody AddKbMemberRequest request
    ) {
        LOGGER.info("【知识库】添加成员 | kbId={} | userId={} | role={}", kbId, request.getUserId(), request.getMemberRole());
        KbMemberVO result = knowledgeBaseWriteUseCase.addMember(kbId, request.getUserId(), request.getMemberRole());
        LOGGER.info("【知识库】成员已添加 | kbId={} | userId={}", kbId, request.getUserId());
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /**
     * 移除知识库成员。
     *
     * @param kbId   知识库 ID
     * @param userId 用户 ID
     * @return 操作结果
     */
    @DeleteMapping("/{kbId}/members/{userId}")
    public ApiResponse<Void> removeMember(
        @PathVariable("kbId") Long kbId,
        @PathVariable("userId") Long userId
    ) {
        LOGGER.info("【知识库】移除成员 | kbId={} | userId={}", kbId, userId);
        knowledgeBaseWriteUseCase.removeMember(kbId, userId);
        LOGGER.info("【知识库】成员已移除 | kbId={} | userId={}", kbId, userId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /**
     * 分块预览接口。
     * 基于请求中的参数对文本进行分块预览，不写入任何存储。
     * 文档级参数（chunk 策略等）现在由上传时的预设模版管理，预览时需从请求体传入。
     *
     * @param kbId    知识库 ID
     * @param payload 预览请求体，需包含 text/chunkSize/chunkOverlap/chunkSeparator 字段
     * @return 分块预览结果
     */
    @PostMapping("/{kbId}/preview-chunks")
    public ApiResponse<Map<String, Object>> previewChunks(
        @PathVariable("kbId") Long kbId,
        @RequestBody Map<String, Object> payload
    ) {
        return previewChunksInternal(kbId, payload);
    }

    private ApiResponse<Map<String, Object>> previewChunksInternal(Long kbId, Map<String, Object> payload) {
        String text = payload.get("text") != null ? payload.get("text").toString() : "";
        int chunkSize = payload.get("chunkSize") instanceof Number ? ((Number) payload.get("chunkSize")).intValue() : 512;
        int chunkOverlap = payload.get("chunkOverlap") instanceof Number ? ((Number) payload.get("chunkOverlap")).intValue() : 128;
        String separator = payload.get("chunkSeparator") != null ? payload.get("chunkSeparator").toString() : "\n";

        java.util.List<String> chunks = splitText(text, chunkSize, chunkOverlap, separator);
        java.util.List<java.util.Map<String, Object>> chunkList = new java.util.ArrayList<java.util.Map<String, Object>>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            java.util.Map<String, Object> c = new java.util.LinkedHashMap<String, Object>();
            c.put("chunkNo", i + 1);
            c.put("chunkText", chunks.get(i));
            c.put("charCount", chunks.get(i).length());
            chunkList.add(c);
        }
        java.util.Map<String, Object> result = new java.util.LinkedHashMap<String, Object>();
        result.put("totalChunks", chunks.size());
        result.put("chunkSize", chunkSize);
        result.put("chunkOverlap", chunkOverlap);
        result.put("chunks", chunkList);
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    @GetMapping("/{kbId}/graph")
    public ApiResponse<Map<String, Object>> getGraphData(
        @PathVariable Long kbId,
        @RequestParam(value = "sourceKind", required = false, defaultValue = "inferred") String sourceKind,
        @RequestParam(value = "sourceNamespace", required = false) String sourceNamespace
    ) {
        if (!"inferred".equals(sourceKind) && !"declared".equals(sourceKind) && !"all".equals(sourceKind)) {
            throw new IllegalArgumentException("sourceKind must be inferred, declared, or all");
        }
        if (sourceNamespace != null && sourceNamespace.length() > 64) {
            throw new IllegalArgumentException("sourceNamespace length must not exceed 64");
        }
        KnowledgeBaseDetailVO kb = requireKnowledgeBaseAccess(kbId);
        LOGGER.info("【知识库】获取图谱数据 | kbId={} | sourceKind={} | sourceNamespace={}",
                kbId, sourceKind, sourceNamespace);
        Map<String, Object> data = pythonServiceGateway.graphFullGraph(
                String.valueOf(kbId), sourceKind, sourceNamespace);
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    /**
     * 查询当前知识库的声明式关系来源登记和受控同步历史。同步仍是同步请求，不复用异步任务中心。
     */
    @GetMapping("/{kbId}/relationship-sources")
    public ApiResponse<Map<String, Object>> listRelationshipSources(
            @PathVariable Long kbId,
            @RequestParam(value = "sourceNamespace", required = false) String sourceNamespace,
            @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
            @RequestParam(value = "pageSize", required = false, defaultValue = "20") Integer pageSize) {
        if (sourceNamespace != null && sourceNamespace.length() > 64) {
            throw new IllegalArgumentException("sourceNamespace length must not exceed 64");
        }
        requireKnowledgeBaseAccess(kbId);
        return ApiResponse.success(relationshipSourceUseCase.list(
                kbId, sourceNamespace, pageNo, pageSize), TraceIdHolder.getOrCreate());
    }

    /**
     * 按已登记的来源范围重放最近一次受控 manifest。调用方不能提交替代 manifest。
     */
    @PostMapping("/{kbId}/relationship-sources/{sourceId}/rerun")
    public ApiResponse<Map<String, Object>> rerunRelationshipSource(
            @PathVariable Long kbId,
            @PathVariable Long sourceId,
            @RequestParam(value = "dryRun", required = false, defaultValue = "false") boolean dryRun) {
        requireKnowledgeBaseAccess(kbId);
        return ApiResponse.success(
                relationshipSourceUseCase.rerun(kbId, sourceId, dryRun), TraceIdHolder.getOrCreate());
    }

    /**
     * 预校验当前知识库的声明式关系 manifest。浏览器只能通过控制面访问，不能直接调用 Python 内部接口。
     */
    @PostMapping("/{kbId}/relationship-sources/validate")
    public ApiResponse<Map<String, Object>> validateRelationshipSource(
            @PathVariable Long kbId,
            @RequestBody Map<String, Object> manifest) {
        requireKnowledgeBaseAccess(kbId);
        validateManifestKnowledgeBase(kbId, manifest);
        LOGGER.info("【声明关系】预校验来源 | kbId={} | namespace={}",
                kbId, manifest.get("sourceNamespace"));
        return ApiResponse.success(
                pythonServiceGateway.validateRelationshipSource(manifest), TraceIdHolder.getOrCreate());
    }

    /**
     * 执行当前知识库范围内的声明式关系同步。正文索引和既有 inferred 图不参与本接口的写入或回滚。
     */
    @PostMapping("/{kbId}/relationship-sources/sync")
    public ApiResponse<Map<String, Object>> syncRelationshipSource(
            @PathVariable Long kbId,
            @RequestParam(value = "dryRun", required = false, defaultValue = "false") boolean dryRun,
            @RequestBody Map<String, Object> manifest) {
        requireKnowledgeBaseAccess(kbId);
        validateManifestKnowledgeBase(kbId, manifest);
        LOGGER.info("【声明关系】同步来源 | kbId={} | namespace={} | dryRun={}",
                kbId, manifest.get("sourceNamespace"), dryRun);
        String traceId = TraceIdHolder.getOrCreate();
        if (dryRun) {
            return ApiResponse.success(pythonServiceGateway.syncRelationshipSource(manifest, true), traceId);
        }
        RelationshipSyncRunContext runContext = RelationshipSyncRunContext.create(traceId);
        Map<String, Object> report = pythonServiceGateway.syncRelationshipSource(manifest, false, runContext);
        relationshipSourceUseCase.record(kbId, manifest, report, runContext);
        Map<String, Object> response = new java.util.LinkedHashMap<>(report);
        response.put("run_id", runContext.getRunId());
        response.put("trace_id", traceId);
        return ApiResponse.success(response, traceId);
    }

    private KnowledgeBaseDetailVO requireKnowledgeBaseAccess(Long kbId) {
        KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.get(kbId);
        permissionCheckService.requireAccess(
                "kb", kb.getId(), kb.getVisibilityScope(), kb.getTeamId(), kb.getOwnerId());
        return kb;
    }

    private void validateManifestKnowledgeBase(Long kbId, Map<String, Object> manifest) {
        if (manifest == null || manifest.isEmpty() || manifest.get("kbId") == null
                || !String.valueOf(kbId).equals(String.valueOf(manifest.get("kbId")).trim())) {
            throw new IllegalArgumentException("manifest kbId must match path kbId");
        }
    }

    private java.util.List<String> splitText(String text, int chunkSize, int chunkOverlap, String separator) {
        java.util.List<String> result = new java.util.ArrayList<String>();
        if (text == null || text.isEmpty()) {
            return result;
        }
        int step = chunkSize - chunkOverlap;
        if (step <= 0) {
            step = chunkSize;
        }
        for (int start = 0; start < text.length(); start += step) {
            int end = Math.min(start + chunkSize, text.length());
            result.add(text.substring(start, end));
            if (end == text.length()) {
                break;
            }
        }
        return result;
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
}
