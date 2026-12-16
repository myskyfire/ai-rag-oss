package com.airag.application.search;

import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.domain.retention.LifecycleState;
import com.airag.domain.search.vo.SearchHitVO;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 检索结果的条目可见性过滤（能力 3 前置 + 能力 3 主体）。
 *
 * <h3>为什么必须在 Java 侧做，而不是在向量库</h3>
 *
 * <p>方案原文写「检索默认过滤 {@code lifecycle_state=active}」，但实际核查发现：
 * <b>Qdrant payload 与 OpenSearch {@code _source} 里都没有 {@code status} 字段</b>
 * （见 {@code app/infra/storage.py} 的 payload 构造）。若在存储层加 {@code status} 过滤，
 * 会匹配不到任何文档，<b>所有检索结果直接变空</b>。</p>
 *
 * <p>因此只能在 Java 侧「命中之后、返回之前」按 DB 里的真实状态过滤。代价是多一次
 * 批量状态查询（命中数通常 10-50，一次 {@code selectBatchIds} 足够），但语义正确。</p>
 *
 * <h3>默认关闭是硬性要求</h3>
 *
 * <p>这是唯一会改变检索返回内容的开关。历史数据里存在大量 {@code status='draft'} 或
 * 其它非 {@code active} 值的条目（上传时就是 draft，成功后转 active），一旦默认开启，
 * 这些条目会突然从检索结果里消失，属于不可接受的静默行为变更。</p>
 *
 * <h3>两道过滤的分工</h3>
 * <ul>
 *   <li>{@code status}：数据处理阶段可见性（draft/active/failed），由
 *       {@code rag.search.filter-item-status} 控制。</li>
 *   <li>{@code lifecycleState}：治理策略可见性（archived/pending_purge），由
 *       {@code rag.search.filter-lifecycle-state} 控制。</li>
 * </ul>
 * <p>两者独立开关、独立配置，因为它们的业务语义与风险不同：前者是「数据没准备好」，
 * 后者是「数据被策略下线」。合在一个开关里会导致想只开归档过滤时必须连带放开 draft。</p>
 */
@Component
public class SearchItemStatusFilter {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchItemStatusFilter.class);

    /** 视为「可被检索」的状态集合。空配置表示不做过滤。 */
    private static final Set<String> DEFAULT_VISIBLE_STATUSES = Set.of("active");

    /**
     * 生命周期可被默认检索的状态集合。
     *
     * <p>{@code pending_purge} 故意<b>不</b>在其中：条目已过保留期、正在等物理清理，
     * 此时仍返回给用户看，会让「已清理」的承诺落空。而 {@code archived} 可用
     * {@code includeArchived=true} 显式召回。</p>
     */
    private static final Set<String> DEFAULT_VISIBLE_LIFECYCLE = Set.of(
            LifecycleState.ACTIVE.getCode());

    private final KnowledgeItemRepository knowledgeItemRepository;

    /**
     * status 过滤总开关，默认 false。开启后才按 {@link #visibleStatuses} 过滤。
     */
    @Value("${rag.search.filter-item-status:false}")
    private boolean enabled;

    /**
     * 允许出现在检索结果里的 status 值（逗号分隔），默认只有 active。
     *
     * <p>之所以做成可配：不同环境的历史数据 status 取值可能不同，硬编码 active
     * 会让存量数据全部消失。灰度时可以先配上 {@code active,draft} 观察影响面。</p>
     */
    @Value("${rag.search.visible-item-statuses:active}")
    private String visibleStatusesConfig;

    /**
     * lifecycleState 过滤总开关，默认 false。
     *
     * <p>与 status 开关分开，理由见类注释「两道过滤的分工」。</p>
     */
    @Value("${rag.search.filter-lifecycle-state:false}")
    private boolean lifecycleFilterEnabled;

    /**
     * 默认允许的生命周期状态（逗号分隔），默认只有 active。
     */
    @Value("${rag.search.visible-lifecycle-states:active}")
    private String visibleLifecycleStatesConfig;

    public SearchItemStatusFilter(KnowledgeItemRepository knowledgeItemRepository) {
        this.knowledgeItemRepository = knowledgeItemRepository;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isLifecycleFilterEnabled() {
        return lifecycleFilterEnabled;
    }

    /**
     * 按条目状态过滤命中列表（不带 includeArchived，走默认可见范围）。
     *
     * <p>fail-open：查状态失败时**返回原列表**，不做过滤。理由与其它能力一致——
     * 过滤是实现治理的手段，不能因为查不到状态就让用户搜不到东西。</p>
     *
     * @param hits 检索命中列表（可为 null）
     * @return 过滤后的列表；未开启或查询失败时返回原引用
     */
    public List<SearchHitVO> filter(List<SearchHitVO> hits) {
        return filter(hits, false);
    }

    /**
     * 按条目状态与生命周期过滤命中列表。
     *
     * @param hits            检索命中列表（可为 null）
     * @param includeArchived true=额外召回已归档条目（{@code pending_purge} 仍不返回）
     * @return 过滤后的列表；两道开关都关闭或查询失败时返回原引用
     */
    public List<SearchHitVO> filter(List<SearchHitVO> hits, boolean includeArchived) {
        if (hits == null || hits.isEmpty()) {
            return hits;
        }
        boolean needStatusFilter = enabled;
        boolean needLifecycleFilter = lifecycleFilterEnabled;
        if (!needStatusFilter && !needLifecycleFilter) {
            return hits;
        }
        Set<String> visibleStatuses = needStatusFilter ? resolveVisibleStatuses() : null;
        Set<String> visibleLifecycle = needLifecycleFilter
                ? resolveVisibleLifecycleStates(includeArchived) : null;
        if ((needStatusFilter && visibleStatuses.isEmpty())
                || (needLifecycleFilter && visibleLifecycle.isEmpty())) {
            // 配置成空表示不过滤——不能把「没配」解释成「全都不许看」
            LOGGER.warn("【检索状态过滤】可见集合为空，跳过过滤");
            return hits;
        }

        try {
            List<Long> itemIds = new ArrayList<Long>();
            for (SearchHitVO hit : hits) {
                Long id = parseItemId(hit.getItemId());
                if (id != null) {
                    itemIds.add(id);
                }
            }
            if (itemIds.isEmpty()) {
                return hits;
            }

            Map<Long, KnowledgeItemEntity> entityById = new HashMap<Long, KnowledgeItemEntity>();
            List<KnowledgeItemEntity> entities = knowledgeItemRepository.selectBatchIds(itemIds);
            if (entities != null) {
                for (KnowledgeItemEntity entity : entities) {
                    if (entity != null && entity.getId() != null) {
                        entityById.put(entity.getId(), entity);
                    }
                }
            }

            List<SearchHitVO> kept = new ArrayList<SearchHitVO>(hits.size());
            int droppedByStatus = 0;
            int droppedByLifecycle = 0;
            for (SearchHitVO hit : hits) {
                Long id = parseItemId(hit.getItemId());
                if (id == null) {
                    // itemId 解析不出来的保留：宁可多返回，不可因数据不规范而丢结果
                    kept.add(hit);
                    continue;
                }
                KnowledgeItemEntity entity = entityById.get(id);
                if (entity == null) {
                    // DB 里查不到该条目（可能已被硬删）——保留。
                    // 索引残留由补偿/巡检链路处理，不在检索路径上做删除判断。
                    kept.add(hit);
                    continue;
                }
                if (needStatusFilter) {
                    String status = entity.getStatus();
                    if (status != null && !visibleStatuses.contains(status.toLowerCase())) {
                        droppedByStatus++;
                        continue;
                    }
                }
                if (needLifecycleFilter) {
                    String lifecycle = entity.getLifecycleState();
                    // 存量数据 lifecycle_state 可能为 null（脚本未跑或新增列未回填），
                    // 按 ACTIVE 处理——把「没标记」当成「正常」比当成「已归档」安全
                    String normalized = LifecycleState.fromCode(lifecycle).getCode();
                    if (!visibleLifecycle.contains(normalized)) {
                        droppedByLifecycle++;
                        continue;
                    }
                }
                kept.add(hit);
            }

            if (droppedByStatus > 0 || droppedByLifecycle > 0) {
                LOGGER.info("【检索状态过滤】已过滤命中 | 状态={} | 生命周期={} | 保留={} | includeArchived={}",
                        droppedByStatus, droppedByLifecycle, kept.size(), includeArchived);
            }
            return kept;
        } catch (Exception e) {
            LOGGER.warn("【检索状态过滤】查询失败，降级为不过滤", e);
            return hits;
        }
    }

    /**
     * 解析配置的可见状态集合；配置为空或非法时返回默认 {@code active}。
     */
    private Set<String> resolveVisibleStatuses() {
        return resolveCsv(visibleStatusesConfig, DEFAULT_VISIBLE_STATUSES, true);
    }

    /**
     * 解析可见生命周期集合。
     *
     * @param includeArchived true 时把 {@code archived} 加入可见集合
     */
    private Set<String> resolveVisibleLifecycleStates(boolean includeArchived) {
        Set<String> base = resolveCsv(visibleLifecycleStatesConfig, DEFAULT_VISIBLE_LIFECYCLE, true);
        if (!includeArchived) {
            // 配置里就算写了 archived，未传 includeArchived 也不召回：
            // 参数是请求级的显式意图，优先级高于配置默认值
            Set<String> copy = new HashSet<String>(base);
            copy.remove(LifecycleState.ARCHIVED.getCode());
            return copy;
        }
        Set<String> copy = new HashSet<String>(base);
        copy.add(LifecycleState.ARCHIVED.getCode());
        return copy;
    }

    private Set<String> resolveCsv(String raw, Set<String> fallback, boolean lowerCase) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        Set<String> result = new HashSet<String>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                result.add(lowerCase ? trimmed.toLowerCase() : trimmed);
            }
        }
        return result.isEmpty() ? fallback : result;
    }

    /**
     * 把 {@code SearchHitVO.itemId}（String）解析为 Long。
     *
     * @return 解析失败返回 null
     */
    private Long parseItemId(String itemId) {
        if (itemId == null || itemId.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(itemId.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
