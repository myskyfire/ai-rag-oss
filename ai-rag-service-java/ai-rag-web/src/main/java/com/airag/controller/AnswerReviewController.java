package com.airag.controller;

import com.airag.application.review.AnswerReviewUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.response.PageVO;
import com.airag.common.trace.TraceIdHolder;
import com.airag.infrastructure.entity.AnswerReviewEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 答案人工审核管理接口（P2-16 骨架，仅管理员）。
 */
@RestController
@RequestMapping("/rag/answer-review")
public class AnswerReviewController {

    private final AnswerReviewUseCase useCase;

    public AnswerReviewController(AnswerReviewUseCase useCase) {
        this.useCase = useCase;
    }

    @GetMapping("/queue")
    public ApiResponse<PageVO<AnswerReviewEntity>> queue(
            @RequestParam(required = false) String status,
            @RequestParam(required = false, defaultValue = "1") Integer pageNo,
            @RequestParam(required = false, defaultValue = "20") Integer pageSize) {
        return ApiResponse.success(useCase.queue(status, pageNo, pageSize), TraceIdHolder.getOrCreate());
    }

    @PostMapping("/{id}/approve")
    public ApiResponse<Void> approve(@PathVariable Long id,
                                     @RequestParam(required = false) String comment) {
        useCase.review(id, true, comment);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    @PostMapping("/{id}/reject")
    public ApiResponse<Void> reject(@PathVariable Long id,
                                    @RequestParam(required = false) String comment) {
        useCase.review(id, false, comment);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }
}
