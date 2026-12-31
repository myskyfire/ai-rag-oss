package com.airag.application.model;

import com.airag.domain.model.dto.CreateModelCommand;
import com.airag.domain.model.dto.ModelConnectionTestResult;
import com.airag.domain.model.dto.ModelDiscoveryRequest;
import com.airag.domain.model.dto.ModelDiscoveryResult;
import com.airag.domain.model.dto.ModelTestRequest;
import com.airag.domain.model.dto.UpdateModelCommand;
import com.airag.domain.model.service.ModelDiscoveryService;
import com.airag.domain.model.service.ModelDomainService;
import com.airag.domain.model.vo.ModelVO;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 模型应用层用例。
 *
 * <p>设计依据：{@code RAG外部模型接入与参数策略设计文档.md}</p>
 *
 * <p>原本为 P2 预留（仅 list 查询），CRUD 已由 ModelDomainService 实现并由
 * ModelController 直接调用；本用例补齐写操作委托，保持应用层分层一致。</p>
 */
@Component
public class ModelUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(ModelUseCase.class);

    private final ModelDomainService modelDomainService;
    private final ModelDiscoveryService modelDiscoveryService;

    public ModelUseCase(ModelDomainService modelDomainService,
                        ModelDiscoveryService modelDiscoveryService) {
        this.modelDomainService = modelDomainService;
        this.modelDiscoveryService = modelDiscoveryService;
    }

    public List<ModelVO> listEnabled() {
        LOGGER.info("【模型】查询启用的模型列表");
        return modelDomainService.listEnabled();
    }

    public List<ModelVO> listEnabled(String source) {
        LOGGER.info("【模型】查询启用的模型列表 | source={}", source);
        return modelDomainService.listEnabled(source);
    }

    public List<ModelVO> listByType(String modelType) {
        LOGGER.info("【模型】按类型查询模型 | modelType={}", modelType);
        return modelDomainService.listByType(modelType);
    }

    public List<ModelVO> listByType(String modelType, String source) {
        LOGGER.info("【模型】按类型查询模型 | modelType={} | source={}", modelType, source);
        return modelDomainService.listByType(modelType, source);
    }

    public ModelVO create(CreateModelCommand command) {
        LOGGER.info("【模型】创建模型 | modelName={} | modelType={} | provider={}",
                command.getModelName(), command.getModelType(), command.getProvider());
        ModelVO result = modelDomainService.create(command);
        LOGGER.info("【模型】模型已创建 | modelId={} | modelCode={}", result.getId(), result.getModelCode());
        return result;
    }

    public ModelVO update(Long id, UpdateModelCommand command) {
        LOGGER.info("【模型】更新模型 | modelId={}", id);
        return modelDomainService.update(id, command);
    }

    public void delete(Long id) {
        LOGGER.info("【模型】删除模型 | modelId={}", id);
        modelDomainService.delete(id);
    }

    public void setDefault(Long id) {
        LOGGER.info("【模型】设为默认模型 | modelId={}", id);
        modelDomainService.setDefault(id);
    }

    public void cancelDefault(Long id) {
        LOGGER.info("【模型】取消默认模型 | modelId={}", id);
        modelDomainService.cancelDefault(id);
    }

    public ModelVO get(Long id) {
        return modelDomainService.getById(id);
    }

    public ModelVO getById(Long id) {
        return get(id);
    }

    public ModelConnectionTestResult testConnection(Long id) {
        LOGGER.info("【模型】测试连接 | modelId={}", id);
        return modelDomainService.testConnection(id);
    }

    /** 保存前用临时参数测试模型（不落库，明文 key 仅本次使用）。 */
    public ModelConnectionTestResult testConnectionDirect(ModelTestRequest request) {
        LOGGER.info("【模型】临时参数测试连接 | modelCode={} modelType={}",
                request == null ? null : request.getModelCode(), request == null ? null : request.getModelType());
        return modelDomainService.testConnectionDirect(request);
    }

    // ══════════════ 平台试用模型池 ══════════════

    public List<ModelVO> listTrial() {
        return modelDomainService.listTrial();
    }

    public ModelVO createTrial(CreateModelCommand command) {
        return modelDomainService.createTrial(command);
    }

    public void deleteTrial(Long id) {
        modelDomainService.deleteTrial(id);
    }

    public ModelVO setTrialEnabled(Long id, Integer enabled) {
        return modelDomainService.setTrialEnabled(id, enabled);
    }

    /** 拉取远程可用模型列表（API Key 仅用于本次请求，不落库、不记录日志） */
    public ModelDiscoveryResult discoverModels(ModelDiscoveryRequest request) {
        LOGGER.info("【模型】拉取远程模型列表 | apiUrl={} modelType={}",
                request.getApiUrl(), request.getModelType());
        return modelDiscoveryService.discover(request);
    }
}
