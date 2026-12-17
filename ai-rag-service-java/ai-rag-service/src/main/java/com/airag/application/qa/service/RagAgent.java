package com.airag.application.qa.service;

import com.airag.application.qa.QuestionContext;
import com.airag.application.qa.handler.QuestionHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * RAG Agent — 需求对齐通道的核心处理引擎。
 *
 * <p>通过 Spring 自动发现所有 {@link QuestionHandler} 实现类（Map 注入），
 * 根据问题的 questionType 分发到对应的处理器。</p>
 *
 * <p>职责：
 * <ul>
 *   <li>从 pending 队列中拉取问题</li>
 *   <li>按 questionType 分发到对应 Handler</li>
 *   <li>将处理结果写回 replied 队列</li>
 * </ul>
 *
 * <p>Phase 2 中，Handler 的具体逻辑将由外部 Claude 驱动，Java 侧负责编排和基础设施。</p>
 *
 * @author RAG Team
 * @since 2026-07-26
 */
@Service
public class RagAgent {

    private static final Logger log = LoggerFactory.getLogger(RagAgent.class);

    private static final DateTimeFormatter ISO_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX").withZone(ZoneId.systemDefault());

    private final Map<String, QuestionHandler> handlerMap;
    private final QaQueueService queueService;
    private final QuestionGuardrail guardrail;

    /**
     * Spring 自动注入所有 QuestionHandler 实现，key 为 supportedType() 返回值。
     */
    public RagAgent(Map<String, QuestionHandler> handlerMap, QaQueueService queueService,
                    QuestionGuardrail guardrail) {
        this.handlerMap = handlerMap;
        this.queueService = queueService;
        this.guardrail = guardrail;
        log.info("RagAgent initialized with {} handlers: {}", handlerMap.size(), handlerMap.keySet());
    }

    // ==================== 对外 API ====================

    /**
     * 提交问题到待处理队列。
     *
     * <p>如果 reviewPolicy 为 auto_all，则同步处理并直接返回结果。</p>
     *
     * @param ctx 问题上下文
     * @return 填充完整元数据的问题上下文
     */
    public QuestionContext submit(QuestionContext ctx) {
        // ── 安全护栏预检：拒绝的问题不进入队列 ──
        QuestionContext.Reply rejection = guardrail.check(ctx);
        if (rejection != null) {
            ctx.setStatus("rejected");
            ctx.setReply(rejection);
            ctx.getReply().setRepliedAt(ISO_FORMATTER.format(Instant.now()));
            log.warn("Question rejected at submit: {} caller={}",
                    ctx.getQuestionId(), ctx.getCallerSystem());
            return ctx;
        }

        QuestionContext saved = queueService.submit(ctx);
        log.info("Question submitted: {} type={} caller={}", saved.getQuestionId(), saved.getQuestionType(), saved.getCallerSystem());
        return saved;
    }

    /**
     * 查询问题的回复状态。
     *
     * @param questionId 问题 ID
     * @param callerSystem 调用方系统标识（用于隔离校验）
     * @return 回复查询结果
     */
    public com.airag.application.qa.ReplyQueryResult getReply(String questionId, String callerSystem) {
        return queueService.getReply(questionId, callerSystem);
    }

    /**
     * 带用户级隔离校验的回复查询。
     *
     * @param isolationKey 当前请求身份的隔离键（subject+actor）；null 表示不做用户级校验（向后兼容）
     */
    public com.airag.application.qa.ReplyQueryResult getReply(String questionId, String callerSystem,
                                                              String isolationKey) {
        return queueService.getReply(questionId, callerSystem, isolationKey);
    }

    // ==================== 批量处理（管理端/定时任务触发） ====================

    /**
     * 处理所有 pending 问题。
     *
     * <p>由管理端或定时任务触发，逐条分发到对应 Handler。</p>
     *
     * @return 处理的问题数
     */
    public int processPending() {
        List<QuestionContext> pending = queueService.listPending();
        int processed = 0;
        for (QuestionContext ctx : pending) {
            try {
                processOne(ctx);
                processed++;
            } catch (Exception e) {
                log.error("Failed to process question: {}", ctx.getQuestionId(), e);
            }
        }
        log.info("Processed {}/{} pending questions", processed, pending.size());
        return processed;
    }

    /**
     * 处理单条问题。
     *
     * @param ctx 问题上下文
     * @return 处理结果（状态为 replied）
     */
    public QuestionContext processOne(QuestionContext ctx) {
        log.info("Processing question: {} type={}", ctx.getQuestionId(), ctx.getQuestionType());

        // 更新状态为 processing
        ctx.setStatus("processing");

        // ── 安全护栏：在 Handler 分发前检查问题内容 ──
        QuestionContext.Reply rejection = guardrail.check(ctx);
        if (rejection != null) {
            ctx.setReply(rejection);
            ctx.setStatus("replied");
            ctx.getReply().setRepliedAt(ISO_FORMATTER.format(Instant.now()));
            queueService.moveToReplied(ctx);
            log.info("Question rejected by guardrail: {} category={}",
                    ctx.getQuestionId(), rejection.getCapabilityMatch() != null
                            ? rejection.getCapabilityMatch().getGapDescription() : "unknown");
            return ctx;
        }

        // 查找对应的 Handler
        QuestionHandler handler = handlerMap.get(ctx.getQuestionType());
        if (handler == null) {
            log.warn("No handler for questionType={}, using fallback", ctx.getQuestionType());
            handler = handlerMap.get("other");
        }

        if (handler == null) {
            // 没有任何可用的 handler，生成默认回复
            ctx = buildFallbackReply(ctx);
        } else {
            try {
                ctx = handler.handle(ctx);
            } catch (Exception e) {
                log.error("Handler {} failed for question {}", handler.supportedType(), ctx.getQuestionId(), e);
                ctx = buildErrorReply(ctx, e);
            }
        }

        // 更新状态和元数据
        ctx.setStatus("replied");
        if (ctx.getReply() != null) {
            ctx.getReply().setRepliedAt(ISO_FORMATTER.format(Instant.now()));
        }

        // 写入 replied 队列
        queueService.moveToReplied(ctx);
        log.info("Question processed: {} type={}", ctx.getQuestionId(), ctx.getQuestionType());
        return ctx;
    }

    // ==================== 追问处理 ====================

    /**
     * 提交追问（follow-up）。
     *
     * <p>追问会携带上一轮的 questionId（followUpTo），Agent 可以读取历史上下文。</p>
     *
     * @param ctx 追问上下文（必须设置 followUpTo）
     * @return 提交结果
     */
    public QuestionContext submitFollowUp(QuestionContext ctx) {
        if (ctx.getFollowUpTo() == null || ctx.getFollowUpTo().isEmpty()) {
            throw new com.airag.common.exception.BizException(
                    com.airag.common.constant.ErrorCodes.BAD_REQUEST,
                    "追问必须指定 followUpTo");
        }

        // 读取上一轮问题，确定轮次
        com.airag.application.qa.ReplyQueryResult prevResult =
                queueService.getReply(ctx.getFollowUpTo(), ctx.getCallerSystem());

        if (!"replied".equals(prevResult.getStatus())) {
            throw new com.airag.common.exception.BizException(
                    com.airag.common.constant.ErrorCodes.BAD_REQUEST,
                    "原问题尚未回复或不存在，无法追问");
        }

        if (!prevResult.isFollowUpAllowed()) {
            throw new com.airag.common.exception.BizException(
                    com.airag.common.constant.ErrorCodes.BAD_REQUEST,
                    "原问题已关闭，不允许继续追问。请人工联系 RAG 平台团队。");
        }

        QuestionContext prevCtx = prevResult.getQuestionContext();
        ctx.setReplyRound(prevCtx.getReplyRound() + 1);

        return submit(ctx);
    }

    // ==================== 内部工具方法 ====================

    /**
     * 构建 fallback 回复（没有任何匹配的 Handler 时使用）。
     */
    private QuestionContext buildFallbackReply(QuestionContext ctx) {
        QuestionContext.Reply reply = new QuestionContext.Reply();
        reply.setSummary("问题类型 " + ctx.getQuestionType() + " 暂不支持自动处理。");
        reply.setDetailedAnswer(
                "您提交的问题类型 `" + ctx.getQuestionType() + "` 目前没有对应的自动处理能力。\n\n" +
                "**建议**：\n" +
                "1. 如果这是紧急问题，请通过人工渠道联系 RAG 平台团队\n" +
                "2. 您也可以尝试将问题重新描述为 `capability_inquiry`（能力询问）或 `usage_guide`（使用指导）类型\n\n" +
                "支持的问题类型：`" + String.join("`, `", handlerMap.keySet()) + "`");
        reply.setFinal(true);
        reply.setReplyRound(1);

        QuestionContext.CapabilityMatch match = new QuestionContext.CapabilityMatch();
        match.setLevel("not_applicable");
        reply.setCapabilityMatch(match);

        ctx.setReply(reply);
        return ctx;
    }

    /**
     * 构建错误回复（Handler 处理异常时使用）。
     */
    private QuestionContext buildErrorReply(QuestionContext ctx, Exception e) {
        QuestionContext.Reply reply = new QuestionContext.Reply();
        reply.setSummary("处理问题时发生内部错误，请稍后重试或联系 RAG 平台团队。");
        reply.setDetailedAnswer(
                "**错误信息**：`" + e.getMessage() + "`\n\n" +
                "此问题已记录，RAG 平台团队将进行调查。");
        reply.setFinal(true);
        reply.setReplyRound(1);

        QuestionContext.CapabilityMatch match = new QuestionContext.CapabilityMatch();
        match.setLevel("not_applicable");
        reply.setCapabilityMatch(match);

        ctx.setReply(reply);
        return ctx;
    }
}
