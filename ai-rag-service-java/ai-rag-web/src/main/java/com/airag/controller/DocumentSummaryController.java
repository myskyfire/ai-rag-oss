package com.airag.controller;

import com.airag.application.item.DocumentSummaryUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.item.vo.DocumentSummaryVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 文档结构化摘要接口。摘要为旁路能力。
 */
@RestController
@RequestMapping("/rag/items")
public class DocumentSummaryController {

    private static final Logger LOGGER = LoggerFactory.getLogger(DocumentSummaryController.class);

    private final DocumentSummaryUseCase documentSummaryUseCase;

    public DocumentSummaryController(DocumentSummaryUseCase documentSummaryUseCase) {
        this.documentSummaryUseCase = documentSummaryUseCase;
    }

    /** 查询知识对象当前摘要。 */
    @GetMapping("/{itemId}/summary")
    public ApiResponse<DocumentSummaryVO> getSummary(@PathVariable("itemId") Long itemId) {
        return ApiResponse.success(documentSummaryUseCase.getByItem(itemId), TraceIdHolder.getOrCreate());
    }

    /** 管理员确认摘要（人工确认优先）。 */
    @PostMapping("/summary/{summaryId}/confirm")
    public ApiResponse<DocumentSummaryVO> confirm(@PathVariable("summaryId") Long summaryId,
                                                  @RequestBody(required = false) ConfirmSummaryRequest request) {
        String json = request == null ? null : request.getConfirmedSummaryJson();
        return ApiResponse.success(documentSummaryUseCase.confirm(summaryId, json), TraceIdHolder.getOrCreate());
    }

    /** 请求重新生成摘要。 */
    @PostMapping("/summary/{summaryId}/regenerate")
    public ApiResponse<DocumentSummaryVO> regenerate(@PathVariable("summaryId") Long summaryId) {
        return ApiResponse.success(documentSummaryUseCase.requestRegenerate(summaryId), TraceIdHolder.getOrCreate());
    }

    public static class ConfirmSummaryRequest {
        private String confirmedSummaryJson;
        public String getConfirmedSummaryJson() { return confirmedSummaryJson; }
        public void setConfirmedSummaryJson(String confirmedSummaryJson) { this.confirmedSummaryJson = confirmedSummaryJson; }
    }
}
