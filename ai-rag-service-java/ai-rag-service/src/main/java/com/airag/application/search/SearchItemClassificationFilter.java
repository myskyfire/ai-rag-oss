package com.airag.application.search;

import cn.hutool.json.JSONUtil;
import com.airag.domain.permission.ClassificationLevel;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.UserRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 检索结果的文档级密级强制过滤（v2.2，元数据体系改造方案 §6）。
 *
 * <h3>与 KB 级可见等级的分层</h3>
 * <ul>
 *   <li><b>KB 级</b>（{@code sensitivityLevel}，{@link com.airag.domain.permission.service.SearchPermissionFilterService}）：
 *       整库对非管理员隐藏的粗开关，决定"这个库能不能搜"。</li>
 *   <li><b>文档级</b>（本类，{@code ext_attrs.classificationLevel}）：库内单条文档的密级，
 *       决定"这条文档某用户能不能看"。管理员豁免。</li>
 * </ul>
 *
 * <h3>判定语义</h3>
 * <p>用户可见等级（{@code sys_user.ext_attrs.clearanceLevel}，缺省 normal）≥ 文档密级
 * （{@code kb_item.ext_attrs.classificationLevel}，缺省 normal）才保留命中。等级定义见
 * {@link ClassificationLevel}。</p>
 *
 * <h3>默认关闭 + fail-open（与状态/ACL 过滤器取向不同，原因如下）</h3>
 * <p>这是安全增强特性，存量文档普遍无密级字段。默认关闭
 * （{@code rag.search.filter-classification-level=false}）保证升级后行为完全不变；
 * 由管理员在确认用户密级已配置后显式开启。开启后若判态查询异常，降级为不过滤并记录
 * WARN（fail-open），避免一次 DB 抖动让全部检索结果为空——密级隔离的强一致由上游 KB
 * 白名单兜底，本过滤器是第二道闸而非唯一防线。</p>
 */
@Component
public class SearchItemClassificationFilter {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchItemClassificationFilter.class);

    /** 文档密级在 kb_item.ext_attrs 中的键 */
    static final String ITEM_CLASSIFICATION_KEY = "classificationLevel";
    /** 用户可见等级在 sys_user.ext_attrs 中的键 */
    static final String USER_CLEARANCE_KEY = "clearanceLevel";

    /** 文档级密级过滤总开关，默认关闭（存量无密级字段，避免误伤）。 */
    @Value("${rag.search.filter-classification-level:false}")
    private boolean enabled;

    private final KnowledgeItemRepository itemRepository;
    private final UserRepository userRepository;

    public SearchItemClassificationFilter(KnowledgeItemRepository itemRepository,
                                          UserRepository userRepository) {
        this.itemRepository = itemRepository;
        this.userRepository = userRepository;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * 按文档级密级过滤命中列表。
     *
     * @param hits 检索命中列表（可为 null）
     * @return 过滤后的列表；未开启 / 管理员 / 无命中 / 异常时返回原引用
     */
    public List<SearchHitVO> filter(List<SearchHitVO> hits) {
        if (!enabled || hits == null || hits.isEmpty()) {
            return hits;
        }
        // 管理员豁免：与 KB 级权限过滤一致，管理员可查看全部密级
        if (PermissionHelper.isAdmin()) {
            return hits;
        }
        Long userId = PermissionHelper.getCurrentUserId();
        if (userId == null) {
            // 无用户上下文（如系统内部调用）：不做文档级判定，交由上游 KB 白名单约束
            return hits;
        }
        try {
            String userClearance = resolveUserClearance(userId);
            ClassificationLevel clearance = ClassificationLevel.fromCode(userClearance);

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
            Map<Long, String> docClassifications = loadClassifications(itemIds);

            List<SearchHitVO> kept = filterByClearance(hits, docClassifications, clearance.getCode());
            if (kept.size() < hits.size()) {
                LOGGER.info("【文档级密级过滤】已剔除越权命中 | user={} | clearance={} | 剔除={} | 保留={}",
                        userId, clearance.getCode(), hits.size() - kept.size(), kept.size());
            }
            return kept;
        } catch (Exception e) {
            LOGGER.warn("【文档级密级过滤】判定失败，降级为不过滤（fail-open）| user={}", userId, e);
            return hits;
        }
    }

    /** 读取用户可见等级；从 sys_user.ext_attrs.clearanceLevel，缺省 normal。 */
    private String resolveUserClearance(Long userId) {
        UserEntity user = userRepository.findById(userId);
        if (user == null || user.getExtAttrs() == null || user.getExtAttrs().isBlank()) {
            return ClassificationLevel.NORMAL.getCode();
        }
        try {
            return JSONUtil.parseObj(user.getExtAttrs()).getStr(USER_CLEARANCE_KEY,
                    ClassificationLevel.NORMAL.getCode());
        } catch (Exception e) {
            LOGGER.warn("【文档级密级过滤】用户 ext_attrs 解析失败，按 normal 处理 | user={}", userId, e);
            return ClassificationLevel.NORMAL.getCode();
        }
    }

    /** 批量读取文档密级：itemId -> classificationLevel（缺省 normal）。 */
    private Map<Long, String> loadClassifications(List<Long> itemIds) {
        Map<Long, String> result = new HashMap<>();
        List<KnowledgeItemEntity> items = itemRepository.findByIds(itemIds);
        if (items == null) {
            return result;
        }
        for (KnowledgeItemEntity item : items) {
            String level = ClassificationLevel.NORMAL.getCode();
            if (item.getExtAttrs() != null && !item.getExtAttrs().isBlank()) {
                try {
                    level = JSONUtil.parseObj(item.getExtAttrs()).getStr(ITEM_CLASSIFICATION_KEY,
                            ClassificationLevel.NORMAL.getCode());
                } catch (Exception e) {
                    LOGGER.warn("【文档级密级过滤】条目 ext_attrs 解析失败，按 normal 处理 | item={}", item.getId(), e);
                }
            }
            result.put(item.getId(), level);
        }
        return result;
    }

    /**
     * 核心判定（包级可见，便于单测）：按用户可见等级过滤命中。
     *
     * @param hits              命中列表
     * @param docClassifications itemId -> 文档密级码（缺省视为 normal）
     * @param userClearanceCode 用户可见等级码
     * @return 保留的命中；无法解析 itemId 的命中（如 FAQ）原样保留
     */
    static List<SearchHitVO> filterByClearance(List<SearchHitVO> hits,
                                               Map<Long, String> docClassifications,
                                               String userClearanceCode) {
        ClassificationLevel clearance = ClassificationLevel.fromCode(userClearanceCode);
        List<SearchHitVO> kept = new ArrayList<>(hits.size());
        for (SearchHitVO hit : hits) {
            Long id = parseItemId(hit);
            if (id != null && !clearance.canViewLevel(docClassifications.get(id))) {
                continue;
            }
            kept.add(hit);
        }
        return kept;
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
