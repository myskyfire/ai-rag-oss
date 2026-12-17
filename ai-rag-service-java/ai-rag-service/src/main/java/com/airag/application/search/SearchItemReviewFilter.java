package com.airag.application.search;

import com.airag.domain.review.ReviewStatus;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 检索结果的审批发布态过滤（P1-7，V1.4 改为默认开启 + fail-closed）。
 *
 * <p>只有 {@code review_status=published} 的条目进入检索与问答；
 * draft/in_review/approved_pending_index/deprecated/archived 一律剔除。团队级审批开关只影响"上传判态"
 * （见 TeamReviewPolicyService），检索阶段统一只认条目自身状态——这样团队策略
 * 与检索可见性自然对齐，无需在 filter 里再读团队配置。</p>
 *
 * <p>默认开启（{@code rag.search.filter-review-status=true}，与 rag.review.enabled 同开同关）。
 * <b>fail-closed</b>：审批开启时若判态查询异常，剔除全部已知条目而非放行——
 * 宁可暂时少返回，也绝不让未审内容借异常窗口泄露。仅紧急回滚时显式设为 false 才 fail-open。</p>
 */
@Component
public class SearchItemReviewFilter {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchItemReviewFilter.class);

    @Value("${rag.search.filter-review-status:true}")
    private boolean enabled;

    private final KnowledgeItemRepository itemRepository;

    public SearchItemReviewFilter(KnowledgeItemRepository itemRepository) {
        this.itemRepository = itemRepository;
    }

    public boolean isEnabled() { return enabled; }

    public List<SearchHitVO> filter(List<SearchHitVO> hits) {
        if (!enabled || hits == null || hits.isEmpty()) {
            return hits;
        }
        List<Long> itemIds = new ArrayList<>();
        for (SearchHitVO hit : hits) {
            Long id = parseItemId(hit);
            if (id != null) {
                itemIds.add(id);
            }
        }
        if (itemIds.isEmpty()) {
            return hits;
        }
        try {
            List<KnowledgeItemEntity> items = itemRepository.findByIds(itemIds);
            // fail-closed：查库返回空/不完整时，未确认发布的条目一律视为不可见
            Set<Long> publishedIds = new HashSet<>();
            if (items != null) {
                for (KnowledgeItemEntity item : items) {
                    if (ReviewStatus.fromCode(item.getReviewStatus()) == ReviewStatus.PUBLISHED) {
                        publishedIds.add(item.getId());
                    }
                }
            }
            List<SearchHitVO> kept = new ArrayList<>(hits.size());
            int dropped = 0;
            for (SearchHitVO hit : hits) {
                Long id = parseItemId(hit);
                if (id != null && !publishedIds.contains(id)) {
                    dropped++;
                    continue;
                }
                kept.add(hit);
            }
            if (dropped > 0) {
                LOGGER.info("【审批态过滤】已剔除未发布/未确认条目 | 剔除={} | 保留={}", dropped, kept.size());
            }
            return kept;
        } catch (Exception e) {
            // fail-closed：异常时剔除全部已知条目，绝不放行未审内容
            LOGGER.warn("【审批态过滤】判定失败，fail-closed 剔除全部已知条目 | count={}", itemIds.size(), e);
            List<SearchHitVO> kept = new ArrayList<>(hits.size());
            for (SearchHitVO hit : hits) {
                Long id = parseItemId(hit);
                if (id == null) {
                    kept.add(hit); // 无法解析 id 的非知识条目（如 FAQ）保留，交由其它过滤器处理
                }
            }
            return kept;
        }
    }

    private static Long parseItemId(SearchHitVO hit) {
        String raw = hit == null ? null : hit.getItemId();
        if (raw == null || raw.isBlank() || raw.startsWith("faq-")) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
