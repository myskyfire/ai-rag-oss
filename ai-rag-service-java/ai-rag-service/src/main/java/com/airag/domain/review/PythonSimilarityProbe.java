package com.airag.domain.review;

import com.airag.infrastructure.gateway.PythonServiceGateway;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * L3 影子相似度探针适配器：把 Python /internal/search/similarity-check 暴露成
 * {@link DocumentPreScanService.SimilarityProbe}。
 *
 * <p>影子模式默认关闭（{@code rag.prescan.l3-similarity-enabled=false}），
 * 开启后也只产出 warning finding，不阻断上传。Gateway 内部已 fail-soft。</p>
 */
@Component
public class PythonSimilarityProbe implements DocumentPreScanService.SimilarityProbe {

    private final PythonServiceGateway gateway;

    public PythonSimilarityProbe(PythonServiceGateway gateway) {
        this.gateway = gateway;
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> findSimilar(String text, Long kbId, double threshold, int topK) {
        Map<String, Object> result = gateway.similarityCheck(
            text, kbId == null ? null : String.valueOf(kbId), null, threshold, topK, null);
        Object matches = result == null ? null : result.get("matches");
        if (!(matches instanceof List<?> list)) {
            return Collections.emptyList();
        }
        return (List<Map<String, Object>>) list;
    }
}
