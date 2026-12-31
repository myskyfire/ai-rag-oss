package com.airag.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import com.airag.application.model.ModelUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.model.dto.CreateModelCommand;
import com.airag.domain.model.dto.ModelConnectionTestResult;
import com.airag.domain.model.dto.ModelDiscoveryRequest;
import com.airag.domain.model.dto.ModelDiscoveryResult;
import com.airag.domain.model.dto.ModelTestRequest;
import com.airag.domain.model.dto.UpdateModelCommand;
import com.airag.domain.model.vo.ModelVO;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

/**
 * 模型配置管理接口。
 *
 * <p>提供 LLM / Embedding / Reranker / FileProcessing / Multimodal / MultimodalEmbedding 模型的完整 CRUD。</p>
 *
 * @author Copilot
 * @since 2026-07-26
 */
@RestController
@RequestMapping("/rag/models")
public class ModelController {

    private static final Logger LOGGER = LoggerFactory.getLogger(ModelController.class);

    private final ModelUseCase modelUseCase;

    public ModelController(ModelUseCase modelUseCase) {
        this.modelUseCase = modelUseCase;
    }

    /** 创建模型 */
    @PostMapping
    @SaCheckLogin
    public ApiResponse<ModelVO> create(@RequestBody CreateModelCommand command) {
        LOGGER.info("【模型】创建模型 | modelName={} | modelType={} | provider={}",
                command.getModelName(), command.getModelType(), command.getProvider());
        ModelVO result = modelUseCase.create(command);
        LOGGER.info("【模型】模型已创建 | modelId={} | modelName={}", result.getId(), result.getModelName());
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /** 更新模型（只更新非 null 字段） */
    @PutMapping("/{id}")
    @SaCheckLogin
    public ApiResponse<ModelVO> update(@PathVariable("id") Long id,
                                       @RequestBody UpdateModelCommand command) {
        LOGGER.info("【模型】更新模型 | modelId={}", id);
        ModelVO result = modelUseCase.update(id, command);
        LOGGER.info("【模型】模型已更新 | modelId={} | modelName={}", result.getId(), result.getModelName());
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /** 禁用模型（逻辑删除） */
    @DeleteMapping("/{id}")
    @SaCheckLogin
    public ApiResponse<Void> delete(@PathVariable("id") Long id) {
        LOGGER.info("【模型】删除模型 | modelId={}", id);
        modelUseCase.delete(id);
        LOGGER.info("【模型】模型已删除 | modelId={}", id);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 设为默认模型（同类型互斥） */
    @PutMapping("/{id}/default")
    @SaCheckLogin
    public ApiResponse<Void> setDefault(@PathVariable("id") Long id) {
        LOGGER.info("【模型】设为默认模型 | modelId={}", id);
        modelUseCase.setDefault(id);
        LOGGER.info("【模型】已设为默认模型 | modelId={}", id);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 取消默认模型 */
    @DeleteMapping("/{id}/default")
    @SaCheckLogin
    public ApiResponse<Void> cancelDefault(@PathVariable("id") Long id) {
        LOGGER.info("【模型】取消默认模型 | modelId={}", id);
        modelUseCase.cancelDefault(id);
        LOGGER.info("【模型】已取消默认模型 | modelId={}", id);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 查询单个模型 */
    @GetMapping("/{id}")
    public ApiResponse<ModelVO> get(@PathVariable("id") Long id) {
        return ApiResponse.success(modelUseCase.getById(id), TraceIdHolder.getOrCreate());
    }

    /** 查询模型列表（可选按类型、来源过滤；不传 source 时保持既有全量可见行为） */
    @GetMapping
    public ApiResponse<List<ModelVO>> list(@RequestParam(required = false) String modelType,
                                           @RequestParam(required = false) String source) {
        if (modelType != null && !modelType.isBlank()) {
            return ApiResponse.success(modelUseCase.listByType(modelType, source), TraceIdHolder.getOrCreate());
        }
        return ApiResponse.success(modelUseCase.listEnabled(source), TraceIdHolder.getOrCreate());
    }

    /** 测试模型连通性 */
    @PostMapping("/{id}/test")
    @SaCheckLogin
    public ApiResponse<ModelConnectionTestResult> testConnection(@PathVariable("id") Long id) {
        LOGGER.info("【模型】测试连接 | modelId={}", id);
        ModelConnectionTestResult result = modelUseCase.testConnection(id);
        LOGGER.info("【模型】连接测试完成 | modelId={} | success={}", id, result.isSuccess());
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /**
     * 保存前用临时参数测试模型连通性（不落库）。
     *
     * <p>供"新增模型"弹窗在填写表单阶段验证模型是否可用；API Key 仅用于本次请求，不落库。</p>
     */
    @PostMapping("/test")
    @SaCheckLogin
    public ApiResponse<ModelConnectionTestResult> testConnectionDirect(
            @RequestBody ModelTestRequest request) {
        LOGGER.info("【模型】临时参数测试连接 | modelCode={} | modelType={}",
                request == null ? null : request.getModelCode(), request == null ? null : request.getModelType());
        ModelConnectionTestResult result = modelUseCase.testConnectionDirect(request);
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }

    /**
     * 拉取远程可用模型列表。
     *
     * <p>按 OpenAI 兼容 {@code /models} 协议拉取，API Key 仅用于本次请求，不落库。</p>
     */
    @PostMapping("/discover")
    @SaCheckLogin
    public ApiResponse<ModelDiscoveryResult> discover(@RequestBody ModelDiscoveryRequest request) {
        LOGGER.info("【模型】拉取远程模型列表 | apiUrl={} modelType={}",
                request.getApiUrl(), request.getModelType());
        ModelDiscoveryResult result = modelUseCase.discoverModels(request);
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }
}
