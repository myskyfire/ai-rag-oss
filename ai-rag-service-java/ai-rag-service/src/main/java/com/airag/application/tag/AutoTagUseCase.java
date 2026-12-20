package com.airag.application.tag;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.model.service.ModelDomainService;
import com.airag.domain.model.vo.ModelVO;
import com.airag.infrastructure.entity.KbTagEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.KbTagRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.stereotype.Component;

/**
 * 上传自动打标（元数据体系方案 §5.4 P2，借鉴 WeKnora KnowledgeAutoTagService）。
 *
 * <p>从 KB 标签字典候选中，用 LLM 对文档标题+摘要做分类，命中标签写回 ext_attrs.tags。
 * 默认关闭：需 KB ext_attrs.autoTagEnabled=true 才生效；skipIfTagged=true 时跳过已打标文档。
 * 失败不抛出、不影响主链路（自动打标是旁路增强）。</p>
 */
@Component
public class AutoTagUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(AutoTagUseCase.class);
    private static final double DEFAULT_CONFIDENCE = 0.75;

    private final KbTagRepository tagRepository;
    private final KnowledgeItemRepository itemRepository;
    private final ModelDomainService modelDomainService;
    private final com.airag.framework.config.ApiKeyResolver apiKeyResolver;

    public AutoTagUseCase(KbTagRepository tagRepository,
                          KnowledgeItemRepository itemRepository,
                          ModelDomainService modelDomainService,
                          com.airag.framework.config.ApiKeyResolver apiKeyResolver) {
        this.tagRepository = tagRepository;
        this.itemRepository = itemRepository;
        this.modelDomainService = modelDomainService;
        this.apiKeyResolver = apiKeyResolver;
    }

    /** 自动打标入口。返回本次新增的标签；未启用/无候选/skip 时返回空列表。 */
    public List<String> autoTag(Long itemId) {
        KnowledgeItemEntity item = itemRepository.findById(itemId);
        if (item == null) {
            return List.of();
        }
        Long kbId = item.getKbId();
        String extAttrs = item.getExtAttrs();
        JSONObject cfg = safeParse(extAttrs);
        if (!cfg.getBool("autoTagEnabled", false)) {
            return List.of();
        }
        List<String> existing = KnowledgeItemRepository.extractTagNamesFromExtAttrs(extAttrs);
        if (cfg.getBool("autoTagSkipIfTagged", true) && !existing.isEmpty()) {
            return List.of();
        }
        List<KbTagEntity> candidates = tagRepository.listByKb(kbId);
        if (candidates.isEmpty()) {
            LOGGER.info("【自动打标】无候选标签，跳过 | itemId={} | kbId={}", itemId, kbId);
            return List.of();
        }
        List<String> candidateNames = candidates.stream().map(KbTagEntity::getName).toList();
        double threshold = cfg.getDouble("autoTagConfidence", DEFAULT_CONFIDENCE);

        String title = item.getTitle() == null ? "" : item.getTitle();
        String summary = item.getSummary() == null ? "" : item.getSummary();
        String prompt = buildPrompt(title, summary, candidateNames);

        try {
            OpenAiChatModel model = resolveChatModel(kbId);
            if (model == null) {
                LOGGER.warn("【自动打标】无可用 LLM，跳过 | itemId={}", itemId);
                return List.of();
            }
            String raw = ChatClient.builder(model).build().prompt().user(prompt).call().content();
            List<String> picked = parsePickedTags(raw, candidateNames, threshold);
            if (picked.isEmpty()) {
                return List.of();
            }
            Set<String> merged = new LinkedHashSet<>(existing);
            merged.addAll(picked);
            JSONObject updated = safeParse(extAttrs);
            updated.set("tags", new ArrayList<>(merged));
            itemRepository.updateMeta(itemId, null, null, null, null, updated.toString());
            LOGGER.info("【自动打标】完成 | itemId={} | kbId={} | 新增={}", itemId, kbId, picked);
            return picked;
        } catch (Exception e) {
            LOGGER.warn("【自动打标】失败（不影响主流程）| itemId={} | msg={}", itemId, e.getMessage());
            return List.of();
        }
    }

    /** 纯解析：从 LLM 输出中抽取标签名，仅保留候选集合内且置信度达阈值的项。便于单测。 */
    static List<String> parsePickedTags(String raw, List<String> candidates, double threshold) {
        List<String> result = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return result;
        }
        Set<String> candidateSet = new LinkedHashSet<>(candidates);
        try {
            String json = extractJsonObject(raw);
            JSONObject obj = JSONUtil.parseObj(json);
            JSONArray tags = obj.getJSONArray("tags");
            if (tags == null) {
                return result;
            }
            for (Object o : tags) {
                if (!(o instanceof JSONObject item)) {
                    continue;
                }
                String name = item.getStr("name");
                double conf = item.getDouble("confidence", 1.0);
                if (name != null && candidateSet.contains(name) && conf >= threshold && !result.contains(name)) {
                    result.add(name);
                }
            }
        } catch (Exception e) {
            LOGGER.debug("【自动打标】解析 LLM 输出失败，返回空 | raw={}", raw);
        }
        return result;
    }

    /** 容错提取 JSON 对象（LLM 常带 ```json 包裹或前后说明文字）。 */
    static String extractJsonObject(String raw) {
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        return (start >= 0 && end > start) ? raw.substring(start, end + 1) : raw;
    }

    static String buildPrompt(String title, String summary, List<String> candidates) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是知识库标签分类器。请从给定候选标签中，选择最匹配文档内容的标签。\n");
        sb.append("仅输出 JSON：{\"tags\":[{\"name\":\"候选标签名\",\"confidence\":0.0~1.0}]}。\n");
        sb.append("只能使用候选标签中的名称，不得新造标签；无匹配时返回 {\"tags\":[]}。\n");
        sb.append("候选标签：").append(JSONUtil.toJsonStr(candidates)).append("\n");
        sb.append("文档标题：").append(title).append("\n");
        sb.append("文档摘要：").append(summary.length() > 1000 ? summary.substring(0, 1000) : summary).append("\n");
        return sb.toString();
    }

    private static JSONObject safeParse(String extAttrs) {
        if (extAttrs == null || extAttrs.isBlank()) {
            return JSONUtil.createObj();
        }
        try {
            return JSONUtil.parseObj(extAttrs);
        } catch (Exception e) {
            return JSONUtil.createObj();
        }
    }

    private OpenAiChatModel resolveChatModel(Long kbId) {
        try {
            ModelVO model = modelDomainService.getDefaultByType("llm");
            if (model == null || model.getApiUrl() == null) {
                return null;
            }
            String baseUrl = com.airag.framework.config.OpenAiBaseUrlNormalizer.normalize(model.getApiUrl());
            String apiKey = apiKeyResolver.resolve(model.getApiKeyRef());
            OpenAIClient client = OpenAIOkHttpClient.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .build();
            // Spring AI 2.1.0：流式实际走 options 的 baseUrl + apiKey，需配全
            OpenAiChatOptions.Builder options = OpenAiChatOptions.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .model(model.getModelCode())
                .temperature(0.2)
                .maxTokens(300);
            // 富化场景默认关 think（更快）
            options.extraBody(java.util.Map.of("enable_thinking", false));
            return OpenAiChatModel.builder().openAiClient(client).options(options.build()).build();
        } catch (Exception e) {
            LOGGER.warn("【自动打标】构建 LLM 失败 | msg={}", e.getMessage());
            return null;
        }
    }
}
