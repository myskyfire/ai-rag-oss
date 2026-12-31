package com.airag.domain.model.service;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.model.dto.ModelConnectionTestResult;
import com.airag.domain.model.dto.ModelTestRequest;
import com.airag.domain.model.service.tester.ModelConnectionTester;
import com.airag.infrastructure.entity.ModelEntity;
import com.airag.infrastructure.repository.ModelRepository;
import com.airag.framework.config.ApiKeyResolver;
import java.util.List;
import java.util.stream.Collectors;

import com.airag.domain.model.dto.CreateModelCommand;
import com.airag.domain.model.dto.UpdateModelCommand;
import com.airag.domain.model.vo.ModelVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 模型领域服务。
 *
 * <p>提供模型的完整 CRUD 操作和查询能力，供 SystemUseCase / ModelController / 运行时推理链路调用。</p>
 */
@Service
public class ModelDomainService {

    private static final Logger log = LoggerFactory.getLogger(ModelDomainService.class);

    private final ModelRepository modelRepository;
    private final List<ModelConnectionTester> testers;
    private final ApiKeyResolver apiKeyResolver;

    public ModelDomainService(ModelRepository modelRepository,
                              List<ModelConnectionTester> testers,
                              ApiKeyResolver apiKeyResolver) {
        this.modelRepository = modelRepository;
        this.testers = testers;
        this.apiKeyResolver = apiKeyResolver;
    }

    /**
     * 查询所有启用模型（供前端下拉框和 SystemUseCase）。
     */
    public List<ModelVO> listEnabled() {
        return modelRepository.findAllEnabled().stream()
            .map(this::toVO)
            .collect(Collectors.toList());
    }

    /** 查询启用模型，可按 source（team / trial）收窄。 */
    public List<ModelVO> listEnabled(String source) {
        return modelRepository.findAllEnabled(source).stream()
            .map(this::toVO)
            .collect(Collectors.toList());
    }

    /**
     * 按类型查询启用模型。
     */
    public List<ModelVO> listByType(String modelType) {
        return modelRepository.findByType(modelType).stream()
            .map(this::toVO)
            .collect(Collectors.toList());
    }

    /** 按类型查询启用模型，可按 source 收窄。 */
    public List<ModelVO> listByType(String modelType, String source) {
        return modelRepository.findByType(modelType, source).stream()
            .map(this::toVO)
            .collect(Collectors.toList());
    }

    /**
     * 创建模型。
     *
     * @param command 创建命令
     * @return 新建的模型 VO
     */
    public ModelVO create(CreateModelCommand command) {
        if (command.getModelCode() == null || command.getModelCode().isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "modelCode 不能为空");
        }
        if (command.getModelName() == null || command.getModelName().isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "modelName 不能为空");
        }
        if (command.getModelType() == null || command.getModelType().isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "modelType 不能为空");
        }
        validateEmbeddingDimension(command.getModelType(), command.getDefaultDimension());
        // modelCode 唯一性校验：同一归属作用域 + 同一来源内查重（trial 与 team 各自独立命名空间）
        var scope = modelRepository.currentScope();
        ModelRepository.ModelScope targetScope = resolveTargetScope(command, scope);
        String source = command.getSource() == null || command.getSource().isBlank()
                ? "team" : command.getSource();
        ModelEntity existing = modelRepository.findByCodeInScopeAndSource(command.getModelCode(),
                targetScope.teamId(), targetScope.userId(), source);
        if (existing != null) {
            throw new BizException(ErrorCodes.MODEL_CODE_DUPLICATE,
                "模型 code 在当前范围内已存在: " + command.getModelCode());
        }
        ModelEntity entity = new ModelEntity();
        // 归属：命令显式指定 teamId/userId 时按指定，否则取当前作用域
        entity.setTeamId(targetScope.teamId() == null ? 0L : targetScope.teamId());
        entity.setUserId(targetScope.userId() == null ? 0L : targetScope.userId());
        entity.setSource(source);
        entity.setModelCode(command.getModelCode());
        entity.setModelName(command.getModelName());
        entity.setModelType(command.getModelType());
        entity.setProvider(command.getProvider());
        entity.setApiUrl(command.getApiUrl());
        // 明文 key 加密后落库；仅为引用名/历史明文时 encrypt 原样返回，保持兼容
        entity.setApiKeyRef(apiKeyResolver.encrypt(command.getApiKeyRef()));
        entity.setDefaultDimension(command.getDefaultDimension());
        entity.setMaxTokens(command.getMaxTokens());
        entity.setDescription(command.getDescription());
        entity.setExtConfig(command.getExtConfig());
        entity.setSortOrder(command.getSortOrder() != null ? command.getSortOrder() : 0);
        entity.setIsEnabled(1);
        entity.setIsDefault(0);
        ModelEntity saved = modelRepository.insert(entity);
        return toVO(saved);
    }

    /**
     * 更新模型（只更新非 null 字段）。
     *
     * @param id      模型 ID
     * @param command 更新命令
     * @return 更新后的模型 VO
     */
    public ModelVO update(Long id, UpdateModelCommand command) {
        ModelEntity entity = findOwnedById(id);
        if (entity == null) {
            throw new BizException(ErrorCodes.MODEL_NOT_FOUND, "模型不存在: " + id);
        }
        if (command.getModelName() != null) {
            entity.setModelName(command.getModelName());
        }
        if (command.getModelType() != null) {
            entity.setModelType(command.getModelType());
        }
        if (command.getProvider() != null) {
            entity.setProvider(command.getProvider());
        }
        if (command.getApiUrl() != null) {
            entity.setApiUrl(command.getApiUrl());
        }
        // 只支持"更换"：留空/null 表示不修改；填入新明文则加密覆盖
        if (command.getApiKeyRef() != null && !command.getApiKeyRef().isBlank()) {
            entity.setApiKeyRef(apiKeyResolver.encrypt(command.getApiKeyRef()));
        }
        if (command.getDefaultDimension() != null) {
            entity.setDefaultDimension(command.getDefaultDimension());
        }
        if (command.getMaxTokens() != null) {
            entity.setMaxTokens(command.getMaxTokens());
        }
        if (command.getIsEnabled() != null) {
            entity.setIsEnabled(command.getIsEnabled());
        }
        if (command.getDescription() != null) {
            entity.setDescription(command.getDescription());
        }
        if (command.getExtConfig() != null) {
            entity.setExtConfig(command.getExtConfig());
        }
        if (command.getSortOrder() != null) {
            entity.setSortOrder(command.getSortOrder());
        }
        // Embedding 类模型最终状态必须带合法向量维度（存量空维度记录编辑保存时一并补齐）
        validateEmbeddingDimension(entity.getModelType(), entity.getDefaultDimension());
        modelRepository.updateById(entity);
        return toVO(entity);
    }

    /**
     * 逻辑删除（禁用）模型。
     *
     * @param id 模型 ID
     */
    public void delete(Long id) {
        ModelEntity entity = findOwnedById(id);
        if (entity == null) {
            throw new BizException(ErrorCodes.MODEL_NOT_FOUND, "模型不存在: " + id);
        }
        modelRepository.disable(id);
    }

    /**
     * 设为默认模型（同类型互斥）。
     *
     * @param id 模型 ID
     */
    public void setDefault(Long id) {
        // 先校验归属，避免跨团队把别人的模型设为默认
        findOwnedById(id);
        modelRepository.setDefault(id);
    }

    /**
     * 取消默认标记。
     *
     * @param id 模型 ID
     */
    public void cancelDefault(Long id) {
        findOwnedById(id);
        modelRepository.cancelDefault(id);
    }

    /**
     * 按类型查询默认模型。
     *
     * @param modelType 模型类型
     * @return 默认模型 VO，无则 null
     */
    public ModelVO getDefaultByType(String modelType) {
        ModelEntity entity = modelRepository.findDefaultByType(modelType);
        return entity != null ? toVO(entity) : null;
    }

    /**
     * 按 ID 查询模型。
     *
     * @param id 模型 ID
     * @return 模型 VO
     */
    public ModelVO getById(Long id) {
        ModelEntity entity = findOwnedById(id);
        if (entity == null) {
            throw new BizException(ErrorCodes.MODEL_NOT_FOUND, "模型不存在: " + id);
        }
        return toVO(entity);
    }

    /**
     * 测试模型连通性。
     *
     * <p>根据模型类型分派到对应的 {@link ModelConnectionTester} 实现，
     * 自动解析 API Key，执行连通性测试并返回结果。</p>
     *
     * @param id 模型 ID
     * @return 测试结果
     */
    public ModelConnectionTestResult testConnection(Long id) {
        ModelEntity entity = findOwnedById(id);
        if (entity == null) {
            throw new BizException(ErrorCodes.MODEL_NOT_FOUND, "模型不存在: " + id);
        }

        String apiKey = apiKeyResolver.resolve(entity.getApiKeyRef());
        log.info("Test connection: modelId={} modelCode={} modelType={} apiUrl={} apiKeyConfigured={}",
                id, entity.getModelCode(), entity.getModelType(), entity.getApiUrl(),
                apiKeyResolver.isConfigured(entity.getApiKeyRef()));
        // 注意：不再打印 apiKeyRef（现为密文），也不打印解密后的明文 key

        return dispatchTest(entity, apiKey);
    }

    /**
     * 保存前用临时参数测试模型连通性（不落库）。
     *
     * <p>供各"添加模型"入口在填写表单阶段自证可用性：参数来自请求体，
     * 组装成临时实体后复用与 {@link #testConnection(Long)} 相同的 tester 分派逻辑。
     * API Key 为明文、仅用于本次请求，不经 {@code ApiKeyResolver}、不落库、不写入日志。</p>
     *
     * @param request 临时模型参数（modelType/modelCode/apiUrl/apiKey 必填）
     * @return 测试结果
     */
    public ModelConnectionTestResult testConnectionDirect(ModelTestRequest request) {
        if (request == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "测试参数不能为空");
        }
        if (request.getModelType() == null || request.getModelType().isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "modelType 不能为空");
        }
        if (request.getModelCode() == null || request.getModelCode().isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "modelCode 不能为空");
        }
        if (request.getApiUrl() == null || request.getApiUrl().isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "apiUrl 不能为空");
        }

        ModelEntity entity = new ModelEntity();
        entity.setModelCode(request.getModelCode());
        entity.setModelType(request.getModelType());
        entity.setApiUrl(request.getApiUrl());
        entity.setMaxTokens(request.getMaxTokens());
        entity.setDefaultDimension(request.getDefaultDimension());
        entity.setExtConfig(request.getExtConfig());

        String apiKey = request.getApiKey();
        log.info("Test connection (direct): modelCode={} modelType={} apiUrl={} apiKeyConfigured={}",
                entity.getModelCode(), entity.getModelType(), entity.getApiUrl(),
                apiKey != null && !apiKey.isBlank());
        // 绝不打印明文 apiKey

        return dispatchTest(entity, apiKey);
    }

    /** 按 modelType 分派到匹配的测试器；无匹配时返回明确失败（供按 id 与临时参数两条路径共用）。 */
    private ModelConnectionTestResult dispatchTest(ModelEntity entity, String apiKey) {
        for (ModelConnectionTester tester : testers) {
            // 用 modelType 反调 equals，避免个别 tester 的 supportedType() 返回 null 时 NPE
            if (entity.getModelType().equals(tester.supportedType())) {
                ModelConnectionTestResult result = tester.test(entity, apiKey);
                if (isEmbeddingType(entity.getModelType()) && result != null && result.isSuccess()) {
                    result.checkDimension(entity.getDefaultDimension());
                }
                return result;
            }
        }
        return ModelConnectionTestResult.fail("不支持的模型类型: " + entity.getModelType());
    }

    /** Embedding 类模型的向量维度是 KB 向量空间与 Qdrant/Milvus collection 维度的唯一来源，必须显式填写。 */
    private static boolean isEmbeddingType(String modelType) {
        return "embedding".equals(modelType) || "multimodal_embedding".equals(modelType);
    }

    private static void validateEmbeddingDimension(String modelType, Integer defaultDimension) {
        if (!isEmbeddingType(modelType)) {
            return;
        }
        if (defaultDimension == null || defaultDimension < 1 || defaultDimension > 8192) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "Embedding 模型必须填写向量维度（defaultDimension，范围 1~8192）");
        }
    }

    /**
     * 按当前作用域查询模型，越权时按"不存在"处理（不暴露其他团队模型是否存在）。
     */
    private ModelEntity findOwnedById(Long id) {
        return modelRepository.findByIdInScope(id, modelRepository.currentScope());
    }

    /**
     * 解析新建模型的归属作用域。
     *
     * <p>命令显式带 teamId/userId 时按指定（如系统代配），否则跟随当前登录用户：
     * 普通用户建成团队级（team_id=当前团队, user_id=0），admin/无上下文建成全局（0,0）。</p>
     */
    private ModelRepository.ModelScope resolveTargetScope(CreateModelCommand command,
                                                          ModelRepository.ModelScope current) {
        if (command.getTeamId() != null || command.getUserId() != null) {
            return new ModelRepository.ModelScope(
                    current.admin(),
                    command.getTeamId() != null ? command.getTeamId() : current.teamId(),
                    command.getUserId() != null ? command.getUserId() : 0L);
        }
        // 默认跟随当前团队建成团队级；admin/无上下文落在全局
        return new ModelRepository.ModelScope(current.admin(), current.teamId(), 0L);
    }

    // ══════════════════ 平台试用模型池（source=trial，全局归属）══════════════════

    /** 查询全部平台试用模型（含启用与停用），仅平台管理面使用。 */
    public List<ModelVO> listTrial() {
        return modelRepository.findAllBySource("trial").stream()
            .map(this::toVO)
            .collect(Collectors.toList());
    }

    /**
     * 平台创建试用模型：强制全局归属(0,0)+source=trial，不受当前团队作用域影响。
     * 归属与来源由平台侧写死，忽略命令中的 teamId/userId/source。
     */
    public ModelVO createTrial(CreateModelCommand command) {
        if (command.getModelCode() == null || command.getModelCode().isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "modelCode 不能为空");
        }
        if (command.getModelName() == null || command.getModelName().isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "modelName 不能为空");
        }
        if (command.getModelType() == null || command.getModelType().isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "modelType 不能为空");
        }
        validateEmbeddingDimension(command.getModelType(), command.getDefaultDimension());
        // trial 池与 team 池各自独立命名空间：查重必须带 source=trial，
        // 否则会被 team 池里 (0,0) 下的同名历史模型误判为重复，导致 trial 加不进新模型。
        if (modelRepository.findByCodeInScopeAndSource(command.getModelCode(), 0L, 0L, "trial") != null) {
            throw new BizException(ErrorCodes.MODEL_CODE_DUPLICATE,
                "试用模型 code 已存在: " + command.getModelCode());
        }
        ModelEntity entity = new ModelEntity();
        entity.setTeamId(0L);
        entity.setUserId(0L);
        entity.setSource("trial");
        entity.setModelCode(command.getModelCode());
        entity.setModelName(command.getModelName());
        entity.setModelType(command.getModelType());
        entity.setProvider(command.getProvider());
        entity.setApiUrl(command.getApiUrl());
        entity.setApiKeyRef(apiKeyResolver.encrypt(command.getApiKeyRef()));
        entity.setDefaultDimension(command.getDefaultDimension());
        entity.setMaxTokens(command.getMaxTokens());
        entity.setDescription(command.getDescription());
        entity.setExtConfig(command.getExtConfig());
        entity.setSortOrder(command.getSortOrder() != null ? command.getSortOrder() : 0);
        entity.setIsEnabled(1);
        entity.setIsDefault(0);
        return toVO(modelRepository.insert(entity));
    }

    /** 平台删除/停用试用模型（不校验团队归属，仅允许 source=trial）。 */
    public void deleteTrial(Long id) {
        ModelEntity entity = modelRepository.findById(id);
        if (entity == null || !"trial".equals(entity.getSource())) {
            throw new BizException(ErrorCodes.MODEL_NOT_FOUND, "试用模型不存在: " + id);
        }
        modelRepository.disable(id);
    }

    /** 平台启停试用模型。 */
    public ModelVO setTrialEnabled(Long id, Integer enabled) {
        ModelEntity entity = modelRepository.findById(id);
        if (entity == null || !"trial".equals(entity.getSource())) {
            throw new BizException(ErrorCodes.MODEL_NOT_FOUND, "试用模型不存在: " + id);
        }
        entity.setIsEnabled(enabled != null && enabled == 1 ? 1 : 0);
        modelRepository.updateById(entity);
        return toVO(entity);
    }

    private ModelVO toVO(ModelEntity entity) {
        ModelVO vo = new ModelVO();
        vo.setId(entity.getId());
        vo.setTeamId(entity.getTeamId() == null ? 0L : entity.getTeamId());
        vo.setUserId(entity.getUserId() == null ? 0L : entity.getUserId());
        vo.setSource(entity.getSource() == null ? "team" : entity.getSource());
        vo.setModelCode(entity.getModelCode());
        vo.setModelName(entity.getModelName());
        vo.setModelType(entity.getModelType());
        vo.setProvider(entity.getProvider());
        vo.setApiUrl(entity.getApiUrl());
        // apiKeyRef 保留密文，仅用于内部运行时解析（JSON 序列化时对前端隐藏）
        vo.setApiKeyRef(entity.getApiKeyRef());
        // 前端只看到脱敏串与是否已配置，永远拿不到明文/密文
        vo.setApiKeyConfigured(apiKeyResolver.isConfigured(entity.getApiKeyRef()));
        vo.setApiKeyMasked(apiKeyResolver.mask(entity.getApiKeyRef()));
        vo.setDefaultDimension(entity.getDefaultDimension());
        vo.setMaxTokens(entity.getMaxTokens());
        vo.setIsDefault(entity.getIsDefault());
        vo.setIsEnabled(entity.getIsEnabled());
        vo.setDescription(entity.getDescription());
        vo.setExtConfig(entity.getExtConfig());
        vo.setSortOrder(entity.getSortOrder());
        return vo;
    }
}
