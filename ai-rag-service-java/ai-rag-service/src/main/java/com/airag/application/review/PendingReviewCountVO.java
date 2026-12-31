package com.airag.application.review;

/**
 * 内容审批待审数汇总（与 /review/pending 工作台的待审 Tab 口径一致）。
 */
public class PendingReviewCountVO {

    /** 待审总数，用于侧栏「内容审批」角标。 */
    private long total;
    private long item;
    private long faq;
    private long deleteRequest;
    private long aclApproval;
    private long answerReview;

    public long getTotal() { return total; }
    public void setTotal(long total) { this.total = total; }

    public long getItem() { return item; }
    public void setItem(long item) { this.item = item; }

    public long getFaq() { return faq; }
    public void setFaq(long faq) { this.faq = faq; }

    public long getDeleteRequest() { return deleteRequest; }
    public void setDeleteRequest(long deleteRequest) { this.deleteRequest = deleteRequest; }

    public long getAclApproval() { return aclApproval; }
    public void setAclApproval(long aclApproval) { this.aclApproval = aclApproval; }

    public long getAnswerReview() { return answerReview; }
    public void setAnswerReview(long answerReview) { this.answerReview = answerReview; }
}
