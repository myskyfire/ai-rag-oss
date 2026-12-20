package com.airag.application.system;

import com.airag.domain.model.service.ModelDomainService;
import com.airag.domain.model.vo.ModelVO;
import com.airag.domain.system.vo.ModelRegistryVO;
import com.airag.infrastructure.entity.AuditLogEntity;
import com.airag.infrastructure.entity.ModelEntity;
import com.airag.infrastructure.entity.TeamEntity;
import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.mapper.AuditLogMapper;
import com.airag.infrastructure.mapper.ModelMapper;
import com.airag.infrastructure.mapper.QueryLogMapper;
import com.airag.infrastructure.mapper.TeamMapper;
import com.airag.infrastructure.mapper.UserMapper;
import com.airag.infrastructure.entity.QueryLogEntity;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
public class SystemUseCase {

    private static final Logger log = LoggerFactory.getLogger(SystemUseCase.class);

    @Value("${rag.models.embedding:}")
    private String embeddingModels;

    @Value("${rag.models.reranker:}")
    private String rerankerModels;

    private final ModelDomainService modelDomainService;
    private final QueryLogMapper queryLogMapper;
    private final UserMapper userMapper;
    private final TeamMapper teamMapper;
    private final ModelMapper modelMapper;
    private final AuditLogMapper auditLogMapper;

    public SystemUseCase(ModelDomainService modelDomainService, QueryLogMapper queryLogMapper,
                         UserMapper userMapper, TeamMapper teamMapper,
                         ModelMapper modelMapper, AuditLogMapper auditLogMapper) {
        this.modelDomainService = modelDomainService;
        this.queryLogMapper = queryLogMapper;
        this.userMapper = userMapper;
        this.teamMapper = teamMapper;
        this.modelMapper = modelMapper;
        this.auditLogMapper = auditLogMapper;
    }

    /**
     * 平台概览四项计数：用户数 / 团队数 / 模型数 / 审计条数。
     *
     * <p>专供平台管理员概览页统计卡片使用，替代前端用各分页接口 pageSize=1 取 total 的做法。
     * 单项查询失败不影响其它项，降级为 0，保证概览页始终可渲染。</p>
     */
    public Map<String, Object> getPlatformStats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("users", safeCount(() -> userMapper.selectCount(new LambdaQueryWrapper<UserEntity>()) + 1L)); // +1：内置 admin（user_id=0，不在 sys_user 表）
        stats.put("teams", safeCount(() -> teamMapper.selectCount(
                new LambdaQueryWrapper<TeamEntity>().eq(TeamEntity::getStatus, "active"))));
        stats.put("models", safeCount(() -> modelMapper.selectCount(
                new LambdaQueryWrapper<ModelEntity>().eq(ModelEntity::getIsEnabled, 1))));
        stats.put("audits", safeCount(() -> auditLogMapper.selectCount(new LambdaQueryWrapper<AuditLogEntity>())));
        return stats;
    }

    private long safeCount(java.util.function.Supplier<Long> supplier) {
        try {
            Long n = supplier.get();
            return n == null ? 0L : n;
        } catch (Exception e) {
            log.warn("平台统计计数失败: {}", e.getMessage());
            return 0L;
        }
    }

    public ModelRegistryVO getModelRegistry() {
        try {
            List<ModelVO> dbModels = modelDomainService.listEnabled();
            if (!dbModels.isEmpty()) {
                return buildFromDb(dbModels);
            }
        } catch (Exception e) {
            log.warn("从 kb_model 表加载模型列表失败，回退到配置文件: {}", e.getMessage());
        }
        return buildFromConfig();
    }

    public Map<String, Object> getSearchStats() {
        Map<String, Object> result = new LinkedHashMap<>();
        try {
            List<QueryLogEntity> all = queryLogMapper.selectList(new LambdaQueryWrapper<>());
            long total = all.size();
            long zeroResult = all.stream().filter(q -> q.getResultCount() != null && q.getResultCount() == 0).count();
            Map<String, Long> missed = all.stream()
                .filter(q -> q.getResultCount() != null && q.getResultCount() == 0)
                .collect(Collectors.groupingBy(q -> q.getQueryText() != null ? q.getQueryText() : "", Collectors.counting()));
            List<Map<String, Object>> topMissed = missed.entrySet().stream()
                .sorted((a, b) -> b.getValue().compareTo(a.getValue()))
                .limit(10)
                .map(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("query", e.getKey());
                    m.put("count", e.getValue());
                    return m;
                })
                .collect(Collectors.toList());
            result.put("totalSearches", total);
            result.put("zeroResultSearches", zeroResult);
            result.put("missedQueries", topMissed);
        } catch (Exception e) {
            log.warn("获取搜索统计失败: {}", e.getMessage());
            result.put("totalSearches", 0);
            result.put("zeroResultSearches", 0);
            result.put("missedQueries", List.of());
        }
        return result;
    }

    private ModelRegistryVO buildFromDb(List<ModelVO> models) {
        ModelRegistryVO vo = new ModelRegistryVO();
        vo.setEmbedding(toOptions(models, "embedding"));
        vo.setReranker(toOptions(models, "reranker"));
        vo.setFileProcessing(toOptions(models, "file_processing"));
        vo.setLlm(toOptions(models, "llm"));
        vo.setMultimodal(toOptions(models, "multimodal"));
        vo.setMultimodalEmbedding(toOptions(models, "multimodal_embedding"));
        return vo;
    }

    private static List<ModelRegistryVO.ModelOption> toOptions(List<ModelVO> models, String type) {
        return models.stream()
            .filter(m -> type.equals(m.getModelType()))
            .map(m -> new ModelRegistryVO.ModelOption(m.getModelCode(), m.getModelName()))
            .collect(Collectors.toList());
    }

    private ModelRegistryVO buildFromConfig() {
        ModelRegistryVO vo = new ModelRegistryVO();
        vo.setEmbedding(parseModelList(embeddingModels));
        vo.setReranker(parseModelList(rerankerModels));
        vo.setFileProcessing(new ArrayList<>());
        vo.setLlm(new ArrayList<>());
        vo.setMultimodal(new ArrayList<>());
        vo.setMultimodalEmbedding(new ArrayList<>());
        return vo;
    }

    private static List<ModelRegistryVO.ModelOption> parseModelList(String raw) {
        List<ModelRegistryVO.ModelOption> opts = new ArrayList<>();
        if (raw == null || raw.isBlank()) return opts;
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) continue;
            String[] pair = trimmed.split("\\|", 2);
            String value = pair[0].trim();
            String label = pair.length > 1 ? pair[1].trim() : value;
            opts.add(new ModelRegistryVO.ModelOption(value, label));
        }
        return opts;
    }
}
