package com.airag.application.search;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.domain.search.vo.SearchHitVO;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.ExternalIdentityMapEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.ExternalIdentityMapRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 源端文档级 ACL 过滤（P3 安全底线，我们相对 WeKnora 的差异化能力）。
 *
 * <h3>为什么需要</h3>
 * <p>WeKnora 的连接器契约（FetchedItem/DataSourceConfig）不含权限字段，接共享盘/飞书文档时
 * 会把源端无权限文档同步进来并对所有人可见。本过滤器在检索召回后，按 {@code kb_item.acl_json}
 * 中从源端继承的 ACL 做文档级判定，补上这个缺口。</p>
 *
 * <h3>判定语义（fail-closed，绝不 fail-open）</h3>
 * <ul>
 *   <li>管理员：放行（与平台既有 ACL 一致）；</li>
 *   <li>acl 缺失 / mode=inherit / mode=public：保留（继承 KB 白名单 + 平台显式 ACL）；</li>
 *   <li>mode=restricted：外部 allow/deny 用户组 ID 经 {@code external_identity_map} 映射为平台 ID；
 *       <b>deny 优先</b>；当前用户命中 deny 即剔除；allow 为空或当前用户未命中任何 allow 即剔除；</li>
 *   <li>ACL 声明了 restricted 但解析失败 / 外部 ID 映射不到平台 ID：视为不匹配 → 剔除（fail-closed）。</li>
 * </ul>
 *
 * <h3>分层</h3>
 * <p>本过滤器与 {@link SearchItemAclFilter}（平台内显式 deny 规则）独立叠加：
 * 平台规则在前，源端 ACL 在后，任一层拒绝即剔除。</p>
 *
 * @author Copilot
 * @since 2026-12-18
 */
@Component
public class SourceAclFilter {

    private static final Logger LOGGER = LoggerFactory.getLogger(SourceAclFilter.class);

    private final KnowledgeItemRepository itemRepository;
    private final ExternalIdentityMapRepository identityMapRepository;

    /** 总开关。关闭时恒等变换，便于灰度；默认开启（无 ACL 的存量文档不受影响）。 */
    @Value("${rag.search.filter-source-acl:true}")
    private boolean enabled;

    public SourceAclFilter(KnowledgeItemRepository itemRepository,
                           ExternalIdentityMapRepository identityMapRepository) {
        this.itemRepository = itemRepository;
        this.identityMapRepository = identityMapRepository;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * 按源端文档 ACL 过滤命中列表。
     *
     * @param hits 检索命中（itemId 为数字 item 主键）
     * @return 过滤后的命中；开启失败时 fail-closed（返回空），不允许越权放行
     */
    public List<SearchHitVO> filter(List<SearchHitVO> hits) {
        if (!enabled || hits == null || hits.isEmpty()) {
            return hits;
        }
        CurrentIdentity identity = currentIdentity();
        if (identity.admin()) {
            return hits;
        }
        Long currentUserId = identity.userId();
        Long currentTeamId = identity.teamId();

        try {
            // 1. 解析 itemId → 查 kb_item.acl_json
            Map<Long, List<SearchHitVO>> byId = new HashMap<>();
            List<Long> itemIds = new ArrayList<>();
            for (SearchHitVO hit : hits) {
                Long id = parseItemId(hit);
                if (id == null) {
                    continue; // 非 item 命中（faq 等）不在源 ACL 层判定
                }
                byId.computeIfAbsent(id, k -> new ArrayList<>()).add(hit);
                itemIds.add(id);
            }
            if (itemIds.isEmpty()) {
                return hits;
            }
            List<KnowledgeItemEntity> items = itemRepository.findByIds(itemIds);
            Map<Long, KnowledgeItemEntity> itemById = new HashMap<>();
            for (KnowledgeItemEntity item : items) {
                itemById.put(item.getId(), item);
            }

            List<SearchHitVO> kept = new ArrayList<>(hits.size());
            int dropped = 0;
            for (SearchHitVO hit : hits) {
                Long id = parseItemId(hit);
                if (id == null) {
                    kept.add(hit); // 无法判定 item 的命中，交平台 ACL 层，不在此误杀
                    continue;
                }
                KnowledgeItemEntity item = itemById.get(id);
                if (item == null || !isRestrictedBySource(item.getAclJson())) {
                    kept.add(hit);
                    continue;
                }
                if (allows(item.getSourceType() == null ? "" : item.getSourceType().getCode(),
                        item.getAclJson(), currentUserId, currentTeamId)) {
                    kept.add(hit);
                } else {
                    dropped++;
                }
            }
            if (dropped > 0) {
                LOGGER.info("【源端ACL过滤】已剔除无权限命中 | 剔除={} | 保留={}", dropped, kept.size());
            }
            return kept;
        } catch (Exception e) {
            // fail-closed：判定异常时拒绝全部 item 命中，绝不放行越权内容。
            LOGGER.warn("【源端ACL过滤】判定失败，按 fail-closed 拒绝 item 命中 | hits={}", hits.size(), e);
            List<SearchHitVO> safe = new ArrayList<>();
            for (SearchHitVO hit : hits) {
                if (parseItemId(hit) == null) {
                    safe.add(hit);
                }
            }
            return safe;
        }
    }

    /** 判定 restricted 文档是否允许当前用户访问。deny 优先 + 映射失败 fail-closed。 */
    private boolean allows(String sourceType, String aclJson, Long userId, Long teamId) {
        JSONObject acl;
        try {
            acl = JSONUtil.parseObj(aclJson);
        } catch (Exception e) {
            LOGGER.warn("【源端ACL过滤】acl_json 解析失败，fail-closed | sourceType={}", sourceType);
            return false;
        }
        Set<Long> allowUsers = resolvePlatformIds(sourceType, "user", acl.getJSONArray("allowUsers"));
        Set<Long> denyUsers = resolvePlatformIds(sourceType, "user", acl.getJSONArray("denyUsers"));
        Set<Long> allowGroups = resolvePlatformIds(sourceType, "group", acl.getJSONArray("allowGroups"));
        Set<Long> denyGroups = resolvePlatformIds(sourceType, "group", acl.getJSONArray("denyGroups"));

        // deny 优先（个人 + 组）
        if (userId != null && denyUsers.contains(userId)) {
            return false;
        }
        if (teamId != null && denyGroups.contains(teamId)) {
            return false;
        }
        // allow：无 allow 名单 = 无人可访问（restricted 语义）
        boolean userAllowed = userId != null && allowUsers.contains(userId);
        boolean groupAllowed = teamId != null && allowGroups.contains(teamId);
        return userAllowed || groupAllowed;
    }

    /**
     * 把外部 ID 列表映射为平台 ID。未映射的外部 ID 直接丢弃（fail-closed，不猜测）。
     */
    private Set<Long> resolvePlatformIds(String sourceType, String identityType, JSONArray externalIds) {
        Set<Long> result = new LinkedHashSet<>();
        if (externalIds == null || externalIds.isEmpty()) {
            return result;
        }
        Set<String> extIds = new HashSet<>();
        for (Object o : externalIds) {
            if (o != null) {
                extIds.add(String.valueOf(o));
            }
        }
        if (extIds.isEmpty()) {
            return result;
        }
        List<ExternalIdentityMapEntity> mappings =
            identityMapRepository.findByExternalIds(sourceType, identityType, extIds);
        for (ExternalIdentityMapEntity m : mappings) {
            if (m.getPlatformId() != null) { // NULL = 未映射，fail-closed 丢弃
                result.add(m.getPlatformId());
            }
        }
        return result;
    }

    /** mode 是否 restricted；解析失败也视为 restricted（触发 fail-closed）。 */
    private boolean isRestrictedBySource(String aclJson) {
        if (aclJson == null || aclJson.isBlank()) {
            return false;
        }
        try {
            JSONObject acl = JSONUtil.parseObj(aclJson);
            String mode = acl.getStr("mode");
            return mode != null && "restricted".equalsIgnoreCase(mode);
        } catch (Exception e) {
            return true; // 解析失败 → 当作受限，进入 fail-closed 分支
        }
    }

    private Long parseItemId(SearchHitVO hit) {
        String raw = hit.getItemId();
        if (raw == null || raw.isBlank() || raw.startsWith("faq-")) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 当前身份。提取为可覆盖方法，便于安全测试注入身份而不依赖 static mock。 */
    protected CurrentIdentity currentIdentity() {
        return new CurrentIdentity(PermissionHelper.isAdmin(),
            PermissionHelper.getCurrentUserId(), PermissionHelper.getCurrentUserTeamId());
    }

    protected record CurrentIdentity(boolean admin, Long userId, Long teamId) {
    }
}
