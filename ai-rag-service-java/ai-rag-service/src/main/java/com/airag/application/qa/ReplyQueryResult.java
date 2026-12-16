package com.airag.application.qa;

/**
 * 回复查询结果 DTO — QaQueueService.getReply() 的返回类型。
 *
 * @author RAG Team
 * @since 2026-07-26
 */
public class ReplyQueryResult {

    /** pending/processing/replied/not_found */
    private String status;

    /** 仅 status=replied 时有值 */
    private QuestionContext questionContext;

    /** 是否允许继续追问 */
    private boolean followUpAllowed;

    private ReplyQueryResult() {}

    public static ReplyQueryResult pending() {
        ReplyQueryResult r = new ReplyQueryResult();
        r.status = "pending";
        r.followUpAllowed = true;
        return r;
    }

    public static ReplyQueryResult processing() {
        ReplyQueryResult r = new ReplyQueryResult();
        r.status = "processing";
        r.followUpAllowed = true;
        return r;
    }

    public static ReplyQueryResult replied(QuestionContext ctx) {
        ReplyQueryResult r = new ReplyQueryResult();
        r.status = "replied";
        r.questionContext = ctx;
        // 如果已达最大轮次或标记为 final，不允许追问
        r.followUpAllowed = ctx.getReply() != null && !ctx.getReply().isFinal() && ctx.getReplyRound() < 2;
        return r;
    }

    public static ReplyQueryResult notFound() {
        ReplyQueryResult r = new ReplyQueryResult();
        r.status = "not_found";
        r.followUpAllowed = false;
        return r;
    }

    public String getStatus() { return status; }
    public QuestionContext getQuestionContext() { return questionContext; }
    public boolean isFollowUpAllowed() { return followUpAllowed; }
}
