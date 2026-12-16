package com.airag.controller;

import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.search.service.MetadataFieldRegistry;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 检索元数据能力接口。
 *
 * <p>对外暴露检索筛选/排序字段与操作符的受控清单，供前端动态渲染筛选器，
 * 避免调用方猜测 {@code filters}/{@code sortBy} 白名单。</p>
 */
@RestController
@RequestMapping("/rag/metadata")
public class MetadataController {

    private static final Logger LOGGER = LoggerFactory.getLogger(MetadataController.class);

    private final MetadataFieldRegistry metadataFieldRegistry;

    public MetadataController(MetadataFieldRegistry metadataFieldRegistry) {
        this.metadataFieldRegistry = metadataFieldRegistry;
    }

    @GetMapping("/capabilities")
    public ApiResponse<Map<String, Object>> capabilities() {
        LOGGER.info("【元数据】获取检索能力清单");
        return ApiResponse.success(metadataFieldRegistry.buildCapabilities(), TraceIdHolder.getOrCreate());
    }
}
