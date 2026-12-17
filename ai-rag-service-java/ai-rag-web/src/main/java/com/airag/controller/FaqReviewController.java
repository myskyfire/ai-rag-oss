package com.airag.controller;

import com.airag.application.review.FaqReviewUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.response.PageVO;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.faq.vo.FaqDetailVO;
import com.airag.infrastructure.entity.ReviewAuditEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * FAQ 审批接口。与文档审批共用审批词表与留痕表，通过 resource_type=faq 区分。
 */
@RestController
@RequestMapping("/rag/faq-review")
public class FaqReviewController {

    private final FaqReviewUseCase useCase;

    public FaqReviewController(FaqReviewUseCase useCase) {
        this.useCase = useCase;
    }

    /** 待审 FAQ 分页列表：平台超管看全部；团队 ADMIN+ 看本团队。 */
    @GetMapping("/pending")
    public ApiResponse<PageVO<FaqDetailVO>> pending(
            @RequestParam(required = false) Long teamId,
            @RequestParam(required = false) Long kbId,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.success(useCase.listPending(teamId, kbId, keyword, pageNo, pageSize),
                TraceIdHolder.getOrCreate());
    }

    /** 审批通过：in_review → published。 */
    @PostMapping("/{faqId}/approve")
    public ApiResponse<Void> approve(@PathVariable Long faqId,
                                     @RequestBody(required = false) CommentRequest request) {
        useCase.approve(faqId, request == null ? null : request.getComment());
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 审批驳回：in_review → draft，需填写意见。 */
    @PostMapping("/{faqId}/reject")
    public ApiResponse<Void> reject(@PathVariable Long faqId,
                                    @RequestBody(required = false) CommentRequest request) {
        useCase.reject(faqId, request == null ? null : request.getComment());
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** FAQ 审批历史。 */
    @GetMapping("/{faqId}/history")
    public ApiResponse<List<ReviewAuditEntity>> history(@PathVariable Long faqId) {
        return ApiResponse.success(useCase.history(faqId), TraceIdHolder.getOrCreate());
    }

    public static class CommentRequest {
        private String comment;
        public String getComment() { return comment; }
        public void setComment(String comment) { this.comment = comment; }
    }
}
