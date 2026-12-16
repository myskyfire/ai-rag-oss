package com.airag.controller;

import com.airag.application.search.SearchUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.identity.model.UnifiedIdentity;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.domain.search.dto.SearchRequest;
import com.airag.domain.search.vo.SearchResponse;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 检索接口。
 *
 * <p>设计依据：{@code RAG检索与问答链路详细设计文档.md}、{@code RAG接口设计文档（HTTP-MCP）.md} §5.6</p>
 * <p>支持 hybrid / vector / bm25 / title 多路召回模式，结果经 RRF 融合 + rerank 后返回。</p>
 * <p>支持内部用户和第三方系统用户调用，权限检查基于UnifiedIdentity。</p>
 */
@RestController
@RequestMapping("/rag/search")
public class SearchController {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchController.class);

    private final SearchUseCase searchUseCase;
    private final UnifiedIdentityProvider unifiedIdentityProvider;

    public SearchController(SearchUseCase searchUseCase,
                           UnifiedIdentityProvider unifiedIdentityProvider) {
        this.searchUseCase = searchUseCase;
        this.unifiedIdentityProvider = unifiedIdentityProvider;
    }

    @PostMapping
    public ApiResponse<SearchResponse> search(@Valid @RequestBody SearchRequest request) {
        // 记录调用身份信息（用于审计）
        UnifiedIdentity identity = unifiedIdentityProvider.getCurrentIdentity();
        if (identity != null) {
            LOGGER.info("【检索】检索请求 | caller={} | kbs={} | isCrossSystem={}",
                       identity.getCallerIdentifier(),
                       request.getKnowledgeBaseIds(),
                       identity.isCrossSystem());
        }

        SearchResponse response = searchUseCase.search(request);
        LOGGER.info("【检索】检索完成 | hitCount={}",
                response.getHits() != null ? response.getHits().size() : 0);
        return ApiResponse.success(response, TraceIdHolder.getOrCreate());
    }
}
