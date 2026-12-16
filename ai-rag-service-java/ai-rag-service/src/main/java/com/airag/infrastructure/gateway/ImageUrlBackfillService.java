package com.airag.infrastructure.gateway;

import com.airag.domain.item.port.ObjectStorage;
import com.airag.domain.search.vo.SearchHitVO;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 检索命中的内嵌图片回填预签名 URL。
 *
 * <p>设计要点：</p>
 * <ol>
 *   <li>payload 里只存稳定的 {@code image_object_key}，绝不存预签名 URL——URL 会过期，
 *       入库时固化会导致命中后 403；</li>
 *   <li>签名在<b>查询时</b>做，TTL 短（默认 10 分钟）；对最终 topK 命中才签，控制开销；</li>
 *   <li>同一 object_key 在一次请求里只签一次（去重），避免重复命中重复签名；</li>
 *   <li>签名失败只记日志，不阻断检索；已有 imageUrl（整图文件那条路）不覆盖。</li>
 * </ol>
 */
@Component
public class ImageUrlBackfillService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ImageUrlBackfillService.class);

    private final ObjectStorage objectStorage;

    @Value("${rag.minio.preview-url-ttl-seconds:600}")
    private int ttlSeconds;

    public ImageUrlBackfillService(ObjectStorage objectStorage) {
        this.objectStorage = objectStorage;
    }

    /**
     * 为命中结果里有 imageObjectKey 的项回填 imageUrl。
     *
     * @param hits 检索命中（原地修改）
     */
    public void backfill(List<SearchHitVO> hits) {
        if (hits == null || hits.isEmpty()) {
            return;
        }
        Set<String> failed = new LinkedHashSet<>();
        for (SearchHitVO hit : hits) {
            if (hit == null) {
                continue;
            }
            String key = hit.getImageObjectKey();
            if (key == null || key.isBlank()) {
                continue;
            }
            // 已有预签名 URL（整图文件路径）不覆盖
            if (hit.getImageUrl() != null && !hit.getImageUrl().isBlank()) {
                continue;
            }
            if (failed.contains(key)) {
                continue;
            }
            try {
                hit.setImageUrl(objectStorage.presignedGetUrl(key, ttlSeconds));
            } catch (Exception e) {
                failed.add(key);
                LOGGER.warn("命中图片预签名失败，跳过 | objectKey={}", key, e);
            }
        }
    }
}
