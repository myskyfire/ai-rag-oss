package com.airag.domain.permission.service;

import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 检索权限过滤服务。
 *
 * <p>负责为检索链路构造权限过滤条件，在召回前过滤越权结果。</p>
 *
 * <p>设计依据：<a href="RAG权限模型设计.md">RAG权限模型设计</a></p>
 *
 * <p>权限判定逻辑（v1.2，2026-12-13）：</p>
 * <ol>
 *   <li><b>管理员</b>：无过滤限制，可检索全部知识库。</li>
 *   <li><b>普通用户</b>：可检索 public 知识库 + kb_member 表中自己为成员的知识库
 *       + 自己作为 owner 的知识库，再统一排除可见等级为 sensitive/restricted 的知识库。
 *       （sensitivityLevel 的语义是"知识库可见等级"，即整库对非管理员隐藏的粗开关，
 *       与文档级密级 classificationLevel 是两个独立维度，见元数据体系改造方案 §4/§6。）</li>
 * </ol>
 *
 * <p>白名单的权威出口是 {@link #resolveAuthorizedKbIds(List)}：检索链路必须用它把
 * 请求传入的 kbIds 收敛到可见范围。此前 memberKbIds 只计算未消费，导致普通用户
 * 可在请求里指定任意 kbId（或不传 kbIds 走全库）越权检索，v1.2 修复此断链。</p>
 *
 * <p>为什么不用 team_id：</p>
 * <ul>
 *   <li>team 概念太模糊 —— 公司 HR 系统的部门与实际项目协作单位往往不一致</li>
 *   <li>跨部门协作需求 —— 一个知识库的成员可能来自多个部门，team_id 无法表达</li>
 *   <li>kb_member 更加灵活 —— 创建者直接拉人，不用纠结"团队怎么定义"</li>
 *   <li>与 FastGPT 等主流方案一致 —— 成员名单即团队，简单有效</li>
 * </ul>
 *
 * @author Copilot
 * @since 2026-07-02
 * @version 1.1 2026-08-04 从 team_id 过滤改为 kb_member 过滤
 */
@Service
public class SearchPermissionFilterService {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchPermissionFilterService.class);

    /**
     * 无可见知识库时的哨兵 kbId。
     *
     * <p>不能用空列表表示"无权访问"——下游两路召回遇到空 kbIds 会跳过 kb_id 过滤、
     * 退化为全库检索，反而造成越权。KB id 是正数雪花 ID，-1 永不命中任何库，
     * 用它让下游过滤后自然返回空结果。</p>
     */
    private static final long NO_ACCESS_SENTINEL = -1L;

    private final KnowledgeBaseRepository knowledgeBaseRepository;

    public SearchPermissionFilterService(KnowledgeBaseRepository knowledgeBaseRepository) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
    }

    /**
     * 构造检索的权限过滤条件。
     *
     * @return 过滤条件VO，包含可访问的知识库 ID 列表
     */
    public SearchPermissionFilter buildSearchFilter() {
        SearchPermissionFilter filter = new SearchPermissionFilter();

        // 1. 管理员：无过滤限制
        if (PermissionHelper.isAdmin()) {
            filter.setAdmin(true);
            return filter;
        }

        // 2. 普通用户：可检索 public 知识库 + 自己为成员的知识库
        Long userId = PermissionHelper.getCurrentUserId();
        filter.setUserId(userId);

        // 查询用户作为成员的知识库 ID
        List<Long> memberKbIds = knowledgeBaseRepository.findMemberKbIdsForUser(userId);
        filter.setMemberKbIds(memberKbIds);

        // public 知识库：所有已认证用户可检索
        List<Long> publicKbIds = knowledgeBaseRepository.findPublicKbIds();
        filter.setPublicKbIds(publicKbIds);

        // 自己作为 owner 的知识库：与列表页可见性规则一致
        List<Long> ownedKbIds = knowledgeBaseRepository.findOwnedKbIds(userId);
        filter.setOwnedKbIds(ownedKbIds);

        // 3. 知识库可见等级隔离：非管理员需排除 sensitive/restricted 知识库
        //    （管理员已在步骤1中直接返回，此处仅普通用户执行）
        //    注意这是 KB 级粗粒度开关（字段名 sensitivityLevel 保留以零数据迁移），
        //    与文档级密级 classificationLevel 互不影响，后者由召回后过滤器处理。
        List<Long> sensitivedKbIds = knowledgeBaseRepository.findSensitivedKbIds();
        filter.setSensitivityExcludedKbIds(sensitivedKbIds);

        LOGGER.debug("User {} has member={} public={} owned={} KBs, {} sensitive KBs excluded",
                userId, memberKbIds.size(), publicKbIds.size(), ownedKbIds.size(), sensitivedKbIds.size());

        return filter;
    }

    /**
     * 把请求传入的 kbIds 收敛到当前用户有权检索的范围（白名单权威出口）。
     *
     * <p>调用方必须用本方法的返回值覆盖请求里的 kbIds，不得直接使用请求原值。两类越权都在这里堵住：</p>
     * <ul>
     *   <li>请求指定了非成员/非 public/非 own 的 kbId → 从交集里剔除；</li>
     *   <li>请求未指定 kbIds（null/空）→ 用可见白名单填充，避免下游因空 kbIds 走全库检索。</li>
     * </ul>
     *
     * @param filter          {@link #buildSearchFilter()} 构造的权限过滤条件
     * @param requestedKbIds  请求传入的 kbIds，可为 null/空
     * @return 当前用户有权检索的 kbIds（去重、保序）；管理员返回原值（null 仍为 null，代表不限制）
     */
    public List<Long> resolveAuthorizedKbIds(SearchPermissionFilter filter, List<Long> requestedKbIds) {
        if (filter.isAdmin()) {
            return requestedKbIds; // 管理员不受限，null 代表检索全部
        }
        Set<Long> allowed = new LinkedHashSet<>();
        allowed.addAll(filter.getOwnedKbIds());
        allowed.addAll(filter.getPublicKbIds());
        allowed.addAll(filter.getMemberKbIds());
        allowed.removeAll(filter.getSensitivityExcludedKbIds());

        if (allowed.isEmpty()) {
            // 用户无任何可见库 → 哨兵，绝不能返回空列表（下游会退化成全库检索）
            LOGGER.debug("【知识库授权】用户 {} 无可见知识库，返回无命中哨兵", filter.getUserId());
            return List.of(NO_ACCESS_SENTINEL);
        }
        if (requestedKbIds == null || requestedKbIds.isEmpty()) {
            // 未指定范围 → 用可见白名单填充，杜绝空 kbIds 退化成全库检索
            return new ArrayList<>(allowed);
        }
        // 指定范围 → 与白名单求交集，剔除越权 kbId（保序、去重）
        List<Long> result = requestedKbIds.stream()
                .filter(allowed::contains)
                .distinct()
                .collect(Collectors.toList());
        // 交集为空同样不能返回空列表（否则下游全库检索）
        return result.isEmpty() ? List.of(NO_ACCESS_SENTINEL) : result;
    }

    /**
     * 检索权限过滤条件。
     */
    public static class SearchPermissionFilter {
        /** 是否管理员（无过滤限制） */
        private boolean admin;

        /** 当前用户 ID */
        private Long userId;

        /** 用户作为成员的 knowledge base ID 列表 */
        private List<Long> memberKbIds = new ArrayList<>();

        /** public 可见范围的 knowledge base ID 列表 */
        private List<Long> publicKbIds = new ArrayList<>();

        /** 用户作为 owner 的 knowledge base ID 列表 */
        private List<Long> ownedKbIds = new ArrayList<>();

        /** 可见等级排除的知识库 ID 列表（非管理员过滤掉 sensitive/restricted 知识库） */
        private List<Long> sensitivityExcludedKbIds = new ArrayList<>();

        public boolean isAdmin() {
            return admin;
        }

        public void setAdmin(boolean admin) {
            this.admin = admin;
        }

        public Long getUserId() {
            return userId;
        }

        public void setUserId(Long userId) {
            this.userId = userId;
        }

        public List<Long> getMemberKbIds() {
            return memberKbIds;
        }

        public void setMemberKbIds(List<Long> memberKbIds) {
            this.memberKbIds = memberKbIds;
        }

        public List<Long> getPublicKbIds() {
            return publicKbIds;
        }

        public void setPublicKbIds(List<Long> publicKbIds) {
            this.publicKbIds = publicKbIds;
        }

        public List<Long> getOwnedKbIds() {
            return ownedKbIds;
        }

        public void setOwnedKbIds(List<Long> ownedKbIds) {
            this.ownedKbIds = ownedKbIds;
        }

        public List<Long> getSensitivityExcludedKbIds() {
            return sensitivityExcludedKbIds;
        }

        public void setSensitivityExcludedKbIds(List<Long> sensitivityExcludedKbIds) {
            this.sensitivityExcludedKbIds = sensitivityExcludedKbIds;
        }
    }
}
