package com.airag.controller;

import com.airag.application.qa.QuestionContext;
import com.airag.application.qa.ReplyQueryResult;
import com.airag.application.qa.service.RagAgent;
import com.airag.common.response.ApiResponse;
import com.airag.domain.identity.model.UnifiedIdentity;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.common.trace.TraceIdHolder;
import com.airag.controller.request.QaAskRequest;
import com.airag.controller.request.QaGetReplyRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI-to-AI 需求对齐通道 — HTTP REST 控制器。
 *
 * <p>提供 {@code POST /rag/qa/ask} 和 {@code POST /rag/qa/reply} 两个 HTTP 端点，
 * 与 MCP 工具 {@code ragAsk} / {@code ragGetReply} 语义完全一致，供非 MCP 调用方使用。</p>
 *
 * <h3>端点说明</h3>
 * <ul>
 *   <li>{@code POST /rag/qa/ask} — 提交问题到待处理队列</li>
 *   <li>{@code POST /rag/qa/reply} — 查询问题的回复状态和内容</li>
 *   <li>{@code POST /rag/qa/process} — 手动触发处理 pending 队列（管理端）</li>
 * </ul>
 *
 * @author RAG Team
 * @since 2026-07-26
 */
@RestController
@RequestMapping("/rag/qa")
public class QaController {

    private static final Logger log = LoggerFactory.getLogger(QaController.class);

    private final RagAgent ragAgent;
    private final UnifiedIdentityProvider identityProvider;

    public QaController(RagAgent ragAgent, UnifiedIdentityProvider identityProvider) {
        this.ragAgent = ragAgent;
        this.identityProvider = identityProvider;
    }

    /**
     * 提交问题到 AI-to-AI 需求对齐通道。
     *
     * <p>调用方系统（如 AI-OPS）通过此接口向 RAG 平台 Agent 提交问题，
     * 获得 questionId 后通过 {@code /rag/qa/reply} 轮询回复。</p>
     *
     * @param request 问题请求
     * @return questionId + 提交状态
     */
    @PostMapping("/ask")
    public ApiResponse<Map<String, Object>> ask(@Valid @RequestBody QaAskRequest request) {
        QuestionContext ctx = new QuestionContext();
        ctx.setQuestion(request.getQuestion());
        ctx.setQuestionType(request.getQuestionType());
        ctx.setCallerSystem(request.getCallerSystem());
        ctx.setPriority(request.getPriority() != null ? request.getPriority() : "normal");
        ctx.setRelatedDocuments(request.getRelatedDocuments());
        ctx.setContext(request.getContext());
        // 激活 AuthInfo：与 MCP ragAsk 语义一致（subject + actor）
        ctx.setAuthInfo(buildAuthInfo(request.getCallerSystem()));

        QuestionContext saved;
        if (request.getFollowUpTo() != null && !request.getFollowUpTo().isEmpty()) {
            ctx.setFollowUpTo(request.getFollowUpTo());
            saved = ragAgent.submitFollowUp(ctx);
        } else {
            saved = ragAgent.submit(ctx);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("questionId", saved.getQuestionId());
        data.put("status", saved.getStatus());
        data.put("questionType", saved.getQuestionType());
        data.put("callerSystem", saved.getCallerSystem());
        data.put("message", "问题已提交，状态为 " + saved.getStatus()
                + "。请稍后通过 POST /rag/qa/reply 查询回复，questionId=" + saved.getQuestionId());

        log.info("QaController.ask: questionId={} type={} caller={} followUpTo={}",
                saved.getQuestionId(), request.getQuestionType(), request.getCallerSystem(),
                request.getFollowUpTo());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    /**
     * 查询问题的回复状态和内容。
     *
     * <p>调用方通过 questionId 查询之前提交的问题是否已有回复。</p>
     *
     * @param request 查询请求（questionId + callerSystem）
     * @return 回复状态和内容
     */
    @PostMapping("/reply")
    public ApiResponse<Map<String, Object>> getReply(@Valid @RequestBody QaGetReplyRequest request) {
        String isolationKey = currentIsolationKey();
        ReplyQueryResult replyResult = ragAgent.getReply(request.getQuestionId(), request.getCallerSystem(), isolationKey);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("questionId", request.getQuestionId());
        data.put("status", replyResult.getStatus());
        data.put("followUpAllowed", replyResult.isFollowUpAllowed());

        if ("replied".equals(replyResult.getStatus()) && replyResult.getQuestionContext() != null) {
            QuestionContext ctx = replyResult.getQuestionContext();
            Map<String, Object> reply = new LinkedHashMap<>();

            if (ctx.getReply() != null) {
                reply.put("summary", ctx.getReply().getSummary());
                reply.put("detailedAnswer", ctx.getReply().getDetailedAnswer());
                reply.put("replyRound", ctx.getReply().getReplyRound());
                reply.put("isFinal", ctx.getReply().isFinal());
                reply.put("repliedAt", ctx.getReply().getRepliedAt());

                if (ctx.getReply().getCapabilityMatch() != null) {
                    Map<String, Object> capMatch = new LinkedHashMap<>();
                    capMatch.put("level", ctx.getReply().getCapabilityMatch().getLevel());
                    capMatch.put("matchedFeatures", ctx.getReply().getCapabilityMatch().getMatchedFeatures());
                    capMatch.put("gapDescription", ctx.getReply().getCapabilityMatch().getGapDescription());
                    reply.put("capabilityMatch", capMatch);
                }

                if (ctx.getReply().getActionItems() != null) {
                    reply.put("actionItems", ctx.getReply().getActionItems());
                }

                if (ctx.getReply().getReferences() != null) {
                    reply.put("references", ctx.getReply().getReferences());
                }
            }

            data.put("reply", reply);
        }

        log.info("QaController.getReply: questionId={} status={}", request.getQuestionId(), replyResult.getStatus());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    /** 从当前认证身份构造 AuthInfo（subject + actor），无身份时降级为 callerSystem。 */
    private QuestionContext.AuthInfo buildAuthInfo(String callerSystem) {
        UnifiedIdentity identity = identityProvider.getCurrentIdentity();
        QuestionContext.AuthInfo auth = new QuestionContext.AuthInfo();
        if (identity != null) {
            auth.setSystemId(identity.getExternalSystemId() != null
                    ? identity.getExternalSystemId() : callerSystem);
            auth.setExternalUserId(identity.getExternalUserId());
            auth.setInternalUserId(identity.getInternalUserId() != null
                    ? String.valueOf(identity.getInternalUserId()) : null);
            auth.setActorType(identity.getActorType());
            auth.setActorId(identity.getActorId());
            auth.setDelegationMode(identity.getDelegationMode());
        } else {
            auth.setSystemId(callerSystem);
        }
        return auth;
    }

    /** 当前请求身份的隔离键；无 subject 时返回 null（跳过用户级校验，向后兼容）。 */
    private String currentIsolationKey() {
        UnifiedIdentity identity = identityProvider.getCurrentIdentity();
        if (identity == null || identity.getExternalUserId() == null) {
            return null;
        }
        QuestionContext.AuthInfo auth = new QuestionContext.AuthInfo();
        auth.setExternalUserId(identity.getExternalUserId());
        auth.setActorType(identity.getActorType());
        auth.setActorId(identity.getActorId());
        auth.setDelegationMode(identity.getDelegationMode());
        return auth.isolationKey();
    }

    /**
     * 手动触发处理 pending 队列（管理端/调试用）。
     *
     * <p>立即处理所有 pending 状态的问题，无需等待定时调度。</p>
     *
     * @return 处理的问题数
     */
    @PostMapping("/process")
    public ApiResponse<Map<String, Object>> processNow() {
        int processed = ragAgent.processPending();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("processed", processed);
        log.info("QaController.processNow: processed {} questions", processed);
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }
}
