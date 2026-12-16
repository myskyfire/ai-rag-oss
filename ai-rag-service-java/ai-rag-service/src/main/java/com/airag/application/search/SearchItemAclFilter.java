package com.airag.application.search;

import com.airag.domain.permission.service.PermissionCheckService;
import com.airag.domain.search.vo.SearchHitVO;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 检索结果的资源级 ACL 过滤（ACL 断链补齐：显式 deny 覆盖层）。
 *
 * <h3>定位：与 KB 级授权分层，互不替代</h3>
 * <ul>
 *   <li><b>KB 级</b>（{@code SearchPermissionFilterService.resolveAuthorizedKbIds}，已在
 *       SearchUseCase / AskUseCase 上游执行）：决定"这个知识库用户能不能搜"，白名单 =
 *       public + member + owned − sensitive。</li>
 *   <li><b>资源级</b>（本类）：决定"库内某条文档/FAQ 被显式点名拒绝时，从命中里剔除"。
 *       不做 visibility_scope 兜底——那是 KB 级的职责，重复判定会误伤"跨团队但已获
 *       KB 授权"的成员。</li>
 * </ul>
 *
 * <h3>判定语义</h3>
 * <p>deny 优先：某资源只要命中一条适用于当前用户/团队的显式 deny 规则即剔除；
 * 没有任何显式 deny 的命中一律保留（等价于"继承 KB 级授权"）。管理员不受限。</p>
 *
 * <h3>为什么在 Java 侧做</h3>
 * <p>ACL 规则在 MySQL，向量库 payload / OpenSearch _source 里没有 ACL 字段，
 * 无法下推到存储层。与 {@link SearchItemStatusFilter} 同样采用"命中后批量查一次库"
 * 的方式，命中数通常 10-50，一次 IN 查询即可。</p>
 *
 * <h3>默认开启 + fail-open</h3>
 * <p>规则表为空时本过滤器是恒等变换（不会改变任何现有结果），因此可以默认开启。
 * 数据库异常时降级为不过滤并记录 WARN，与状态过滤器保持一致的可用性取向；
 * 权限回收的强一致由 {@code AclVersionService} 的缓存版本失效 + 下游判定兜住。</p>
 */
@Component
public class SearchItemAclFilter {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchItemAclFilter.class);

    private final PermissionCheckService permissionCheckService;

    /** 资源级 ACL 过滤总开关，默认开启（规则表为空时是恒等变换）。 */
    @Value("${rag.search.filter-item-acl:true}")
    private boolean enabled;

    public SearchItemAclFilter(PermissionCheckService permissionCheckService) {
        this.permissionCheckService = permissionCheckService;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * 按文档（item）级显式 ACL 过滤命中列表。
     *
     * @param hits 检索命中列表（可为 null）
     * @return 过滤后的列表；未开启 / 无命中 / 查询失败时返回原引用
     */
    public List<SearchHitVO> filterItems(List<SearchHitVO> hits) {
        return filter(hits, "item");
    }

    /**
     * 按 FAQ 级显式 ACL 过滤命中列表。
     *
     * <p>FAQ 命中在 {@code AskUseCase} 里由 FAQ 标准答案转成 {@code SearchHitVO}，
     * itemId 形如 {@code faq-<id>}，无法当作 item 主键判定，故单独走 faq 资源类型。</p>
     */
    public List<SearchHitVO> filterFaqs(List<SearchHitVO> hits) {
        return filter(hits, "faq");
    }

    private List<SearchHitVO> filter(List<SearchHitVO> hits, String resourceType) {
        if (!enabled || hits == null || hits.isEmpty()) {
            return hits;
        }
        try {
            // 收集可解析为数字的资源 ID；解析不出来的保留（与状态过滤器同口径）
            List<Long> resourceIds = new ArrayList<>();
            List<SearchHitVO> unparseable = new ArrayList<>();
            for (SearchHitVO hit : hits) {
                Long id = parseId(hit, resourceType);
                if (id == null) {
                    unparseable.add(hit);
                } else {
                    resourceIds.add(id);
                }
            }
            if (resourceIds.isEmpty()) {
                return hits;
            }

            Set<Long> denied = permissionCheckService.resolveExplicitlyDenied(resourceType, resourceIds);
            if (denied.isEmpty()) {
                return hits;
            }

            List<SearchHitVO> kept = new ArrayList<>(hits.size());
            int dropped = 0;
            for (SearchHitVO hit : hits) {
                Long id = parseId(hit, resourceType);
                if (id != null && denied.contains(id)) {
                    dropped++;
                    continue;
                }
                kept.add(hit);
            }
            if (dropped > 0) {
                LOGGER.info("【检索ACL过滤】已剔除显式拒绝命中 | type={} | 剔除={} | 保留={}（含无法解析 {}）",
                        resourceType, dropped, kept.size(), unparseable.size());
            }
            return kept;
        } catch (Exception e) {
            LOGGER.warn("【检索ACL过滤】判定失败，降级为不过滤 | type={}", resourceType, e);
            return hits;
        }
    }

    /** 从 hit 中解析资源主键：item 取 itemId，faq 取 faq-前缀后的数字。 */
    private Long parseId(SearchHitVO hit, String resourceType) {
        String raw = hit.getItemId();
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        if ("faq".equals(resourceType)) {
            if (!value.startsWith("faq-")) {
                return null;
            }
            value = value.substring(4);
        } else if (value.startsWith("faq-")) {
            // FAQ 来源的命中不在 item 层判定
            return null;
        }
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
