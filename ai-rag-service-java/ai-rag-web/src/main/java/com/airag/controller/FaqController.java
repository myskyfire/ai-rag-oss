package com.airag.controller;

import com.airag.application.faq.FaqNegativeGenerator;
import com.airag.application.faq.FaqUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.controller.request.CreateFaqRequest;
import com.airag.controller.request.UpdateFaqRequest;
import com.airag.domain.faq.dto.CreateFaqCommand;
import com.airag.domain.faq.dto.UpdateFaqCommand;
import com.airag.domain.faq.vo.FaqDetailVO;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

/**
 * FAQ（常见问题解答）管理接口。
 *
 * <p>设计依据：{@code RAG接口设计文档（HTTP-MCP）.md} §5.5</p>
 */
@RestController
@RequestMapping("/rag")
public class FaqController {

    private static final Logger LOGGER = LoggerFactory.getLogger(FaqController.class);

    private final FaqUseCase faqUseCase;

    public FaqController(FaqUseCase faqUseCase) {
        this.faqUseCase = faqUseCase;
    }

    /** 创建 FAQ */
    @PostMapping("/faqs")
    public ApiResponse<FaqDetailVO> create(@Valid @RequestBody CreateFaqRequest request) {
        LOGGER.info("【FAQ】创建FAQ | kbId={} | question=%.100s", request.getKbId(), request.getQuestion());
        CreateFaqCommand command = new CreateFaqCommand();
        command.setKbId(request.getKbId());
        command.setItemId(request.getItemId());
        command.setQuestion(request.getQuestion());
        command.setQuestionAlias(request.getQuestionAlias());
        command.setNegativeQuestions(request.getNegativeQuestions());
        command.setAnswer(request.getAnswer());
        command.setAnswerSteps(request.getAnswerSteps());
        command.setFaqCategory(request.getFaqCategory());
        command.setProductLine(request.getProductLine());
        command.setSourceType(request.getSourceType());
        command.setSourceUrl(request.getSourceUrl());
        command.setSourceDocKey(request.getSourceDocKey());
        command.setVisibilityScope(request.getVisibilityScope());
        command.setReviewStatus(request.getReviewStatus());
        command.setEffectiveFrom(request.getEffectiveFrom());
        command.setEffectiveTo(request.getEffectiveTo());
        return ApiResponse.success(faqUseCase.create(command), TraceIdHolder.getOrCreate());
    }

    /** AI 生成反例问候选（仅返回候选，前端确认后才写入 FAQ） */
    @PostMapping("/faqs/suggest-negatives")
    public ApiResponse<FaqNegativeGenerator.FaqNegativeSuggestion> suggestNegatives(
            @RequestBody SuggestNegativesRequest request) {
        if (request == null) {
            return ApiResponse.success(
                    FaqNegativeGenerator.FaqNegativeSuggestion.unavailable("请求为空。"),
                    TraceIdHolder.getOrCreate());
        }
        return ApiResponse.success(
                faqUseCase.suggestNegatives(request.getKbId(), request.getQuestion(),
                        request.getQuestionAlias(), request.getAnswer()),
                TraceIdHolder.getOrCreate());
    }

    /** AI 生成相似问候选（仅返回候选，前端确认后才写入 FAQ） */
    @PostMapping("/faqs/suggest-aliases")
    public ApiResponse<FaqNegativeGenerator.FaqAliasSuggestion> suggestAliases(
            @RequestBody SuggestAliasesRequest request) {
        if (request == null) {
            return ApiResponse.success(
                    FaqNegativeGenerator.FaqAliasSuggestion.unavailable("请求为空。"),
                    TraceIdHolder.getOrCreate());
        }
        return ApiResponse.success(
                faqUseCase.suggestAliases(request.getKbId(), request.getQuestion(), request.getAnswer()),
                TraceIdHolder.getOrCreate());
    }

    /** 查询 FAQ 列表（按知识库） */
    @GetMapping("/faqs")
    public ApiResponse<List<FaqDetailVO>> list(@RequestParam(required = false) Long kbId,
                                                @RequestParam(required = false) String productLine,
                                                @RequestParam(required = false) String faqCategory) {
        return ApiResponse.success(faqUseCase.list(kbId, productLine, faqCategory), TraceIdHolder.getOrCreate());
    }

    /** 查询单个 FAQ */
    @GetMapping("/faqs/{faqId}")
    public ApiResponse<FaqDetailVO> get(@PathVariable("faqId") Long faqId) {
        return ApiResponse.success(faqUseCase.get(faqId), TraceIdHolder.getOrCreate());
    }

    /** 更新 FAQ */
    @PutMapping("/faqs/{faqId}")
    public ApiResponse<FaqDetailVO> update(@PathVariable("faqId") Long faqId,
                                           @RequestBody UpdateFaqRequest request) {
        UpdateFaqCommand command = new UpdateFaqCommand();
        command.setFaqId(faqId);
        command.setQuestion(request.getQuestion());
        command.setQuestionAlias(request.getQuestionAlias());
        command.setNegativeQuestions(request.getNegativeQuestions());
        command.setAnswer(request.getAnswer());
        command.setAnswerSteps(request.getAnswerSteps());
        command.setFaqCategory(request.getFaqCategory());
        command.setProductLine(request.getProductLine());
        command.setVisibilityScope(request.getVisibilityScope());
        command.setReviewStatus(request.getReviewStatus());
        command.setEffectiveFrom(request.getEffectiveFrom());
        command.setEffectiveTo(request.getEffectiveTo());
        return ApiResponse.success(faqUseCase.update(command), TraceIdHolder.getOrCreate());
    }

    /** 删除 FAQ */
    @DeleteMapping("/faqs/{faqId}")
    public ApiResponse<Void> delete(@PathVariable("faqId") Long faqId) {
        LOGGER.info("【FAQ】删除FAQ | faqId={}", faqId);
        faqUseCase.delete(faqId);
        LOGGER.info("【FAQ】FAQ已删除 | faqId={}", faqId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 批量导入 FAQ */
    @PostMapping("/faqs/batch-import")
    public ApiResponse<Map<String, Object>> batchImport(@Valid @RequestBody List<CreateFaqRequest> requests) {
        int success = 0;
        int fail = 0;
        List<String> errors = new ArrayList<>();
        for (CreateFaqRequest req : requests) {
            try {
                CreateFaqCommand command = new CreateFaqCommand();
                command.setKbId(req.getKbId());
                command.setQuestion(req.getQuestion());
                command.setQuestionAlias(req.getQuestionAlias());
                command.setNegativeQuestions(req.getNegativeQuestions());
                command.setAnswer(req.getAnswer());
                command.setAnswerSteps(req.getAnswerSteps());
                command.setProductLine(req.getProductLine());
                command.setFaqCategory(req.getFaqCategory());
                command.setSourceType(req.getSourceType() != null ? req.getSourceType() : "import");
                command.setSourceUrl(req.getSourceUrl());
                command.setSourceDocKey(req.getSourceDocKey());
                command.setVisibilityScope(req.getVisibilityScope() != null ? req.getVisibilityScope() : "public");
                // 导入条目默认待审（in_review），审核发布（published）后才进入检索
                command.setReviewStatus(req.getReviewStatus() != null ? req.getReviewStatus() : "in_review");
                command.setEffectiveFrom(req.getEffectiveFrom());
                command.setEffectiveTo(req.getEffectiveTo());
                faqUseCase.create(command);
                success++;
            } catch (Exception e) {
                fail++;
                errors.add("[" + req.getQuestion() + "] " + e.getMessage());
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", requests.size());
        result.put("success", success);
        result.put("fail", fail);
        result.put("errors", errors);
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /** AI 生成反例问请求体。 */
    public static class SuggestNegativesRequest {
        private Long kbId;
        private String question;
        private String questionAlias;
        private String answer;

        public Long getKbId() { return kbId; }
        public void setKbId(Long kbId) { this.kbId = kbId; }
        public String getQuestion() { return question; }
        public void setQuestion(String question) { this.question = question; }
        public String getQuestionAlias() { return questionAlias; }
        public void setQuestionAlias(String questionAlias) { this.questionAlias = questionAlias; }
        public String getAnswer() { return answer; }
        public void setAnswer(String answer) { this.answer = answer; }
    }

    /** AI 生成相似问请求体。 */
    public static class SuggestAliasesRequest {
        private Long kbId;
        private String question;
        private String answer;

        public Long getKbId() { return kbId; }
        public void setKbId(Long kbId) { this.kbId = kbId; }
        public String getQuestion() { return question; }
        public void setQuestion(String question) { this.question = question; }
        public String getAnswer() { return answer; }
        public void setAnswer(String answer) { this.answer = answer; }
    }
}
