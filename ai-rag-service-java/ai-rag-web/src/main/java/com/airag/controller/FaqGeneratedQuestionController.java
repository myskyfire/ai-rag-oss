package com.airag.controller;

import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.FaqGeneratedQuestionEntity;
import com.airag.infrastructure.repository.FaqGeneratedQuestionRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 自动生成的候选问句查询接口（chunk 问题生成产物）。
 *
 * <p>问句由 Python 旁路任务写入 kb_faq_generated_question；本接口供前端/API 查看与管理。
 * 需要登录；按知识库隔离，Question 中的 item 归属由调用方 KB 权限保证（沿用现有 KB 鉴权）。</p>
 */
@RestController
@RequestMapping("/rag/faq-generated-questions")
public class FaqGeneratedQuestionController {

    private final FaqGeneratedQuestionRepository repository;

    public FaqGeneratedQuestionController(FaqGeneratedQuestionRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    public ApiResponse<Map<String, Object>> list(
            @RequestParam("kbId") Long kbId,
            @RequestParam(value = "itemId", required = false) Long itemId,
            @RequestParam(value = "limit", defaultValue = "100") Integer limit) {
        if (PermissionHelper.getCurrentUserId() == null) {
            throw new com.airag.common.exception.BizException(
                    com.airag.common.constant.ErrorCodes.UNAUTHORIZED, "未登录");
        }
        int size = (limit != null && limit > 0) ? Math.min(limit, 500) : 100;
        List<FaqGeneratedQuestionEntity> rows = repository.listByKb(kbId, itemId, size);
        Map<String, Object> data = new HashMap<>();
        data.put("list", rows);
        data.put("total", rows.size());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }
}
