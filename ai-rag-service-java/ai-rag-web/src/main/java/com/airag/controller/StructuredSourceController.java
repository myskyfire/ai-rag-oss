package com.airag.controller;

import com.airag.application.kb.KnowledgeBaseQueryUseCase;
import com.airag.application.structuredsource.api.StructuredSourcePublishCommand;
import com.airag.application.structuredsource.core.StructuredSourcePublishUseCase;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.controller.request.StructuredSourcePublishRequest;
import com.airag.domain.identity.model.UnifiedIdentity;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.domain.kb.vo.KnowledgeBaseDetailVO;
import java.util.Map;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 已登记跨系统的结构化来源发布接口。
 *
 * <p>此接口不面向浏览器或 MCP；请求必须由跨系统 Bearer 身份发起，正文和声明关系均由
 * 服务端从受限 PRD JSON 模板生成。</p>
 */
@RestController
@RequestMapping("/rag/upstream/kbs")
public class StructuredSourceController {

    private final StructuredSourcePublishUseCase structuredSourcePublishUseCase;
    private final UnifiedIdentityProvider unifiedIdentityProvider;
    private final KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase;

    public StructuredSourceController(StructuredSourcePublishUseCase structuredSourcePublishUseCase,
                                      UnifiedIdentityProvider unifiedIdentityProvider,
                                      KnowledgeBaseQueryUseCase knowledgeBaseQueryUseCase) {
        this.structuredSourcePublishUseCase = structuredSourcePublishUseCase;
        this.unifiedIdentityProvider = unifiedIdentityProvider;
        this.knowledgeBaseQueryUseCase = knowledgeBaseQueryUseCase;
    }

    /**
     * 接收已登记上游的结构化来源发布请求。
     *
     * <p>调用方身份仅从跨系统认证上下文取得，不能由请求体覆盖。目标知识库用全局唯一、创建后
     * 不可改的 kbCode 寻址，跨环境稳定。{@code Idempotency-Key} 必须通过 Header 传入；同键同摘要
     * 重放已保存响应，而同键异摘要或仍处理中由用例抛出真实 HTTP 409，
     * 全部响应仍使用统一 {@link ApiResponse} 包装。</p>
     *
     * @param kbCode 路径指定的目标知识库编码
     * @param idempotencyKey 幂等键，长度为 1 至 128 个字符
     * @param request 严格字段白名单的来源、模板与业务内容
     * @return 受控发布结果
     */
    @PostMapping("/{kbCode}/structured-sources/publish")
    public ApiResponse<Map<String, Object>> publish(
            @PathVariable String kbCode,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody StructuredSourcePublishRequest request) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Idempotency-Key must be a non-empty value up to 128 characters");
        }
        UnifiedIdentity identity = unifiedIdentityProvider.getCurrentIdentity();
        if (identity == null || !identity.isCrossSystem() || blank(identity.getSourceSystemId())) {
            throw new BizException(ErrorCodes.FORBIDDEN, "Structured source publishing requires a registered cross-system identity");
        }
        KnowledgeBaseDetailVO kb = knowledgeBaseQueryUseCase.getByCode(kbCode.trim());
        if (kb == null || kb.getId() == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "Knowledge base not found by code: " + kbCode);
        }
        StructuredSourcePublishCommand command = new StructuredSourcePublishCommand();
        command.setKbId(kb.getId());
        command.setKbCode(kb.getKbCode());
        command.setSourceSystemId(identity.getSourceSystemId());
        command.setSourceType(request.getSourceType().trim());
        command.setSourceRef(request.getSourceRef().trim());
        command.setTemplateId(request.getTemplateId().trim());
        command.setTemplateVersion(request.getTemplateVersion().trim());
        command.setInputFormat(request.getInputFormat().trim());
        command.setIdempotencyKey(idempotencyKey.trim());
        command.setContent(request.getContent());
        return ApiResponse.success(structuredSourcePublishUseCase.publish(command), TraceIdHolder.getOrCreate());
    }

    private boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
