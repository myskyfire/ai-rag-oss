package com.airag.application.system;

import com.airag.domain.model.service.ModelDomainService;
import com.airag.domain.model.vo.ModelVO;
import com.airag.domain.system.vo.ModelRegistryVO;
import com.airag.infrastructure.mapper.QueryLogMapper;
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

    public SystemUseCase(ModelDomainService modelDomainService, QueryLogMapper queryLogMapper) {
        this.modelDomainService = modelDomainService;
        this.queryLogMapper = queryLogMapper;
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
