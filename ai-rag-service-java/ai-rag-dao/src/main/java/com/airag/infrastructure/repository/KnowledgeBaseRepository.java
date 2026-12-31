package com.airag.infrastructure.repository;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.domain.enums.MemberRole;
import com.airag.infrastructure.entity.KbMemberEntity;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.mapper.KbMemberMapper;
import com.airag.infrastructure.mapper.KnowledgeBaseMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

/**
 * 知识库数据访问层。只操作 Entity，不返回 VO/DTO。
 */
@Repository
public class KnowledgeBaseRepository {

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KbMemberMapper kbMemberMapper;

    public KnowledgeBaseRepository(@Autowired KnowledgeBaseMapper knowledgeBaseMapper,
                                   @Autowired KbMemberMapper kbMemberMapper) {
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.kbMemberMapper = kbMemberMapper;
    }

    /**
     * 查询全部摘要（返回 Entity 列表）。
     */
    public List<KnowledgeBaseEntity> findAllSummaries() {
        return knowledgeBaseMapper.selectList(
                new LambdaQueryWrapper<KnowledgeBaseEntity>()
                        .ne(KnowledgeBaseEntity::getStatus, "deleted")
                        .orderByAsc(KnowledgeBaseEntity::getId));
    }

    /**
     * 检查知识库编码是否已存在。
     */
    public boolean existsByCode(String kbCode) {
        Long count = knowledgeBaseMapper.selectCount(
                new LambdaQueryWrapper<KnowledgeBaseEntity>()
                        .eq(KnowledgeBaseEntity::getKbCode, kbCode)
                        .ne(KnowledgeBaseEntity::getStatus, "deleted"));
        return count != null && count > 0;
    }

    /**
     * 检查 ID 是否存在。
     */
    public boolean existsById(Long kbId) {
        return knowledgeBaseMapper.selectById(kbId) != null;
    }

    /**
     * 保存新知识库，返回持久化后的 Entity。
     */
    public KnowledgeBaseEntity save(KnowledgeBaseEntity entity) {
        knowledgeBaseMapper.insert(entity);
        return entity;
    }

    /**
     * 按 ID 查询 Entity。
     */
    public KnowledgeBaseEntity findById(Long kbId) {
        return knowledgeBaseMapper.selectById(kbId);
    }

    /**
     * 按 kbCode 查询非删除状态的 Entity。
     */
    public KnowledgeBaseEntity findByCode(String kbCode) {
        return knowledgeBaseMapper.selectOne(
                new LambdaQueryWrapper<KnowledgeBaseEntity>()
                        .eq(KnowledgeBaseEntity::getKbCode, kbCode)
                        .ne(KnowledgeBaseEntity::getStatus, "deleted"));
    }

    /**
     * 查询全部详情 Entity 列表（不含已删除）。
     */
    public List<KnowledgeBaseEntity> findAllDetails() {
        return knowledgeBaseMapper.selectList(
                new LambdaQueryWrapper<KnowledgeBaseEntity>()
                        .ne(KnowledgeBaseEntity::getStatus, "deleted")
                        .orderByAsc(KnowledgeBaseEntity::getId));
    }

    /**
     * 多条件分页查询（MyBatis-Plus Page）。
     */
    public Page<KnowledgeBaseEntity> selectPageByFilter(Long teamId, Long userId, String status, String keyword,
                                                         int pageNo, int pageSize) {
        return selectPageByFilter(teamId, userId, status, keyword, null, null, pageNo, pageSize);
    }

    public Page<KnowledgeBaseEntity> selectPageByFilter(Long teamId, Long userId, String status, String keyword,
                                                         Long parentId, int pageNo, int pageSize) {
        return selectPageByFilter(teamId, userId, status, keyword, parentId, null, pageNo, pageSize);
    }

    public Page<KnowledgeBaseEntity> selectPageByFilter(Long teamId, Long userId, String status, String keyword,
                                                         Long parentId, String kbType, int pageNo, int pageSize) {
        return knowledgeBaseMapper.selectPage(
            new Page<>(pageNo, pageSize),
            buildFilterWrapper(teamId, userId, status, keyword, parentId, kbType));
    }

    private LambdaQueryWrapper<KnowledgeBaseEntity> buildFilterWrapper(Long teamId, Long userId, String status, String keyword) {
        return buildFilterWrapper(teamId, userId, status, keyword, null, null);
    }

    private LambdaQueryWrapper<KnowledgeBaseEntity> buildFilterWrapper(Long teamId, Long userId, String status, String keyword, Long parentId) {
        return buildFilterWrapper(teamId, userId, status, keyword, parentId, null);
    }

    private LambdaQueryWrapper<KnowledgeBaseEntity> buildFilterWrapper(Long teamId, Long userId, String status, String keyword, Long parentId, String kbType) {
        LambdaQueryWrapper<KnowledgeBaseEntity> wrapper = new LambdaQueryWrapper<KnowledgeBaseEntity>()
                .ne(KnowledgeBaseEntity::getStatus, "deleted")
                .orderByAsc(KnowledgeBaseEntity::getId);
        if (teamId != null) {
            wrapper.eq(KnowledgeBaseEntity::getTeamId, teamId);
        }
        if (status != null && !status.isEmpty()) {
            wrapper.eq(KnowledgeBaseEntity::getStatus, status);
        }
        if (keyword != null && !keyword.isEmpty()) {
            wrapper.like(KnowledgeBaseEntity::getKbName, keyword);
        }
        if (parentId != null) {
            if (parentId == 0L) {
                wrapper.and(w -> w.isNull(KnowledgeBaseEntity::getParentId).or().eq(KnowledgeBaseEntity::getParentId, 0L));
            } else {
                wrapper.eq(KnowledgeBaseEntity::getParentId, parentId);
            }
        } else {
            // parentId 未传时默认查根目录（parentId IS NULL OR =0），与前端约定一致
            wrapper.and(w -> w.isNull(KnowledgeBaseEntity::getParentId).or().eq(KnowledgeBaseEntity::getParentId, 0L));
        }
        if (kbType != null && !kbType.isEmpty()) {
            wrapper.eq(KnowledgeBaseEntity::getKbType, kbType);
        }
        // 非 admin 用户只能看到 public/team 的知识库，或自己拥有的 private/personal 知识库
        if (userId != null) {
            wrapper.and(w -> w
                    .and(w2 -> w2.ne(KnowledgeBaseEntity::getVisibilityScope, "private")
                            .or().eq(KnowledgeBaseEntity::getOwnerId, userId))
                    .and(w2 -> w2.ne(KnowledgeBaseEntity::getKbType, "personal")
                            .or().eq(KnowledgeBaseEntity::getOwnerId, userId)));
            // 敏感知识隔离：非管理员排除 sensitive/restricted 知识库
            wrapper.and(w -> w.notIn(KnowledgeBaseEntity::getSensitivityLevel, "sensitive", "restricted")
                    .or().isNull(KnowledgeBaseEntity::getSensitivityLevel));
        }
        return wrapper;
    }

    /**
     * 更新知识库元数据（仅传入非空字段）。
     */
    public void updateMeta(Long kbId, String kbName, String description,
                           String visibilityScope, String status) {
        updateMeta(kbId, kbName, description, visibilityScope, status, null, null);
    }

    public void updateMeta(Long kbId, String kbName, String description,
                           String visibilityScope, String status, String sensitivityLevel) {
        updateMeta(kbId, kbName, description, visibilityScope, status, sensitivityLevel, null);
    }

    public void updateMeta(Long kbId, String kbName, String description,
                           String visibilityScope, String status, Long parentId) {
        updateMeta(kbId, kbName, description, visibilityScope, status, null, parentId);
    }

    public void updateMeta(Long kbId, String kbName, String description,
                           String visibilityScope, String status, String sensitivityLevel, Long parentId) {
        LambdaUpdateWrapper<KnowledgeBaseEntity> wrapper = new LambdaUpdateWrapper<KnowledgeBaseEntity>()
                .eq(KnowledgeBaseEntity::getId, kbId);
        if (kbName != null) {
            wrapper.set(KnowledgeBaseEntity::getKbName, kbName);
        }
        if (description != null) {
            wrapper.set(KnowledgeBaseEntity::getDescription, description);
        }
        if (visibilityScope != null) {
            wrapper.set(KnowledgeBaseEntity::getVisibilityScope, visibilityScope);
        }
        if (status != null) {
            wrapper.set(KnowledgeBaseEntity::getStatus, status);
        }
        if (sensitivityLevel != null) {
            wrapper.set(KnowledgeBaseEntity::getSensitivityLevel, sensitivityLevel);
        }
        if (parentId != null) {
            wrapper.set(KnowledgeBaseEntity::getParentId, parentId);
        }
        knowledgeBaseMapper.update(null, wrapper);
    }

    /**
     * 逻辑删除知识库，同时释放 kbCode 唯一索引以便同名重建。
     */
    public void softDelete(Long kbId) {
        KnowledgeBaseEntity entity = knowledgeBaseMapper.selectById(kbId);
        String freedCode = (entity != null && entity.getKbCode() != null)
                ? entity.getKbCode() + "_del_" + kbId
                : null;
        knowledgeBaseMapper.update(null,
                new LambdaUpdateWrapper<KnowledgeBaseEntity>()
                        .eq(KnowledgeBaseEntity::getId, kbId)
                        .set(KnowledgeBaseEntity::getStatus, "deleted")
                        .set(freedCode != null, KnowledgeBaseEntity::getKbCode, freedCode));
    }

    /**
     * 写入知识库 ext_attrs 配置。
     */
    public void saveExtAttrs(Long kbId, String extAttrsJson) {
        knowledgeBaseMapper.update(null,
                new LambdaUpdateWrapper<KnowledgeBaseEntity>()
                        .eq(KnowledgeBaseEntity::getId, kbId)
                        .set(KnowledgeBaseEntity::getExtAttrs, extAttrsJson));
    }

    /**
     * 获取配置快照（ext_attrs JSON 字符串）。
     */
    public String getConfigSnapshot(Long kbId) {
        KnowledgeBaseEntity entity = knowledgeBaseMapper.selectById(kbId);
        if (entity == null || entity.getExtAttrs() == null) {
            return "{}";
        }
        return entity.getExtAttrs();
    }

    /**
     * 从知识库 ext_attrs 中提取 embedding 模型名称。
     *
     * <p>设计依据：{@code RAG知识库表结构详细设计.md} §8.5.5 ext_attrs.embeddingModel</p>
     *
     * @param kbId 知识库 ID
     * @return embedding 模型名称，未配置时返回 null
     */
    public String getEmbeddingModel(Long kbId) {
        String extAttrs = getConfigSnapshot(kbId);
        if (extAttrs == null || extAttrs.isEmpty() || "{}".equals(extAttrs)) {
            return null;
        }
        try {
            JSONObject json = JSONUtil.parseObj(extAttrs);
            return json.getStr("embeddingModel");
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * 从知识库 ext_attrs 中提取 reranker 模型名称。
     *
     * @param kbId 知识库 ID
     * @return reranker 模型名称，未配置时返回 null
     */
    public String getRerankerModel(Long kbId) {
        String extAttrs = getConfigSnapshot(kbId);
        if (extAttrs == null || extAttrs.isEmpty() || "{}".equals(extAttrs)) {
            return null;
        }
        try {
            JSONObject json = JSONUtil.parseObj(extAttrs);
            return json.getStr("rerankerModel");
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * 从知识库 ext_attrs 中提取 LLM 模型名称。
     *
     * @param kbId 知识库 ID
     * @return LLM 模型名称，未配置时返回 null
     */
    public String getLlmModel(Long kbId) {
        String extAttrs = getConfigSnapshot(kbId);
        if (extAttrs == null || extAttrs.isEmpty() || "{}".equals(extAttrs)) {
            return null;
        }
        try {
            JSONObject json = JSONUtil.parseObj(extAttrs);
            return json.getStr("llmModel");
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * 从知识库 {@code ext_attrs} 中读取保留期天数（能力 3）。
     *
     * <p><b>安全默认值</b>：未配置或配置非法时返回 {@code null}，调用方据此**跳过**该知识库。
     * 这是方案验收标准 4 的硬性要求——「策略只作用于显式配置了保留期的知识库，
     * 未配置的一律不动」。绝不能把「没配」当成「0 天」。</p>
     *
     * @param kbId 知识库 ID
     * @return 保留天数；未配置或非法时返回 {@code null}
     */
    public Integer getRetentionDays(Long kbId) {
        String extAttrs = getConfigSnapshot(kbId);
        if (extAttrs == null || extAttrs.isEmpty() || "{}".equals(extAttrs)) {
            return null;
        }
        try {
            JSONObject json = JSONUtil.parseObj(extAttrs);
            Object raw = json.get("retentionDays");
            if (raw == null) {
                return null;
            }
            int days = raw instanceof Number
                    ? ((Number) raw).intValue()
                    : Integer.parseInt(String.valueOf(raw).trim());
            // <=0 视为未配置：保留 0 天等于「立刻删全库」，配置笔误不能变成事故
            return days > 0 ? Integer.valueOf(days) : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * 查询所有显式配置了保留期的知识库 ID。
     *
     * <p>知识库总量是百级，直接取全量列表在内存里判定比下推 JSON 函数更简单，
     * 也不依赖具体数据库的 JSON 语法。调用方只在每日定时任务里用一次。</p>
     *
     * @return 配置了 {@code ext_attrs.retentionDays}（且 >0）的知识库 ID 列表
     */
    public List<Long> findKbIdsWithRetention() {
        List<KnowledgeBaseEntity> all = findAllDetails();
        List<Long> result = new ArrayList<>();
        for (KnowledgeBaseEntity entity : all) {
            if (entity == null || entity.getId() == null) {
                continue;
            }
            Integer days = getRetentionDays(entity.getId());
            if (days != null) {
                result.add(entity.getId());
            }
        }
        return result;
    }

    /**
     * 查询用户作为成员的所有知识库 ID（用于检索权限过滤）。
     */
    public List<Long> findMemberKbIdsForUser(Long userId) {
        if (userId == null) {
            return new ArrayList<>();
        }
        return kbMemberMapper.selectList(
                new LambdaQueryWrapper<KbMemberEntity>()
                        .eq(KbMemberEntity::getUserId, userId)
                        .eq(KbMemberEntity::getStatus, "active")
                        .select(KbMemberEntity::getKbId))
                .stream()
                .map(KbMemberEntity::getKbId)
                .distinct()
                .collect(Collectors.toList());
    }

    /**
     * 查询所有 public 可见范围的知识库 ID（用于检索权限白名单）。
     *
     * <p>设计依据：RAG权限模型详细设计文档.md §6.3 —— public 知识库所有已认证用户可检索。
     * 不含已删除的知识库。</p>
     */
    public List<Long> findPublicKbIds() {
        return knowledgeBaseMapper.selectList(
                new LambdaQueryWrapper<KnowledgeBaseEntity>()
                        .eq(KnowledgeBaseEntity::getVisibilityScope, "public")
                        .ne(KnowledgeBaseEntity::getStatus, "deleted")
                        .select(KnowledgeBaseEntity::getId))
                .stream()
                .map(KnowledgeBaseEntity::getId)
                .distinct()
                .toList();
    }

    /**
     * 查询指定用户作为 owner 创建的知识库 ID（用于检索权限白名单）。
     *
     * <p>owner 对自己的 private/personal 知识库天然可见（与列表页可见性规则一致）。
     * 不含已删除的知识库。</p>
     */
    public List<Long> findOwnedKbIds(Long userId) {
        if (userId == null) {
            return new ArrayList<>();
        }
        return knowledgeBaseMapper.selectList(
                new LambdaQueryWrapper<KnowledgeBaseEntity>()
                        .eq(KnowledgeBaseEntity::getOwnerId, userId)
                        .ne(KnowledgeBaseEntity::getStatus, "deleted")
                        .select(KnowledgeBaseEntity::getId))
                .stream()
                .map(KnowledgeBaseEntity::getId)
                .distinct()
                .toList();
    }

    /**
     * 查询所有敏感度标签为 sensitive 或 restricted 的知识库 ID（用于检索过滤）。
     */
    public List<Long> findSensitivedKbIds() {
        return knowledgeBaseMapper.selectList(
                new LambdaQueryWrapper<KnowledgeBaseEntity>()
                        .in(KnowledgeBaseEntity::getSensitivityLevel, "sensitive", "restricted")
                        .ne(KnowledgeBaseEntity::getStatus, "deleted")
                        .select(KnowledgeBaseEntity::getId))
                .stream()
                .map(KnowledgeBaseEntity::getId)
                .toList();
    }

    /**
     * 按知识库 ID 查询成员 Entity 列表。
     */
    public List<KbMemberEntity> findMembersByKbId(Long kbId) {
        return kbMemberMapper.selectList(
                new LambdaQueryWrapper<KbMemberEntity>()
                        .eq(KbMemberEntity::getKbId, kbId)
                        .eq(KbMemberEntity::getStatus, "active"));
    }

    /**
     * 添加/激活成员。
     */
    public KbMemberEntity addMember(Long kbId, Long userId, String memberRole) {
        List<KbMemberEntity> existing = kbMemberMapper.selectList(
                new LambdaQueryWrapper<KbMemberEntity>()
                        .eq(KbMemberEntity::getKbId, kbId)
                        .eq(KbMemberEntity::getUserId, userId));
        if (!existing.isEmpty()) {
            KbMemberEntity e = existing.get(0);
            e.setMemberRole(MemberRole.fromCode(memberRole));
            e.setStatus("active");
            kbMemberMapper.updateById(e);
            return e;
        }
        KbMemberEntity entity = new KbMemberEntity();
        entity.setKbId(kbId);
        entity.setUserId(userId);
        entity.setMemberRole(MemberRole.fromCode(memberRole == null ? "member" : memberRole));
        entity.setStatus("active");
        kbMemberMapper.insert(entity);
        return entity;
    }

    /**
     * 移除成员。
     */
    public void removeMember(Long kbId, Long userId) {
        kbMemberMapper.update(null,
                new LambdaUpdateWrapper<KbMemberEntity>()
                        .eq(KbMemberEntity::getKbId, kbId)
                        .eq(KbMemberEntity::getUserId, userId)
                        .set(KbMemberEntity::getStatus, "removed"));
    }

    /**
     * 统计某父目录下的子节点数（非 deleted 状态）。
     */
    public int countChildren(Long parentId) {
        Long count = knowledgeBaseMapper.selectCount(
                new LambdaQueryWrapper<KnowledgeBaseEntity>()
                        .eq(KnowledgeBaseEntity::getParentId, parentId)
                        .ne(KnowledgeBaseEntity::getStatus, "deleted"));
        return count != null ? count.intValue() : 0;
    }

    /**
     * 沿 parent_id 链向上追溯路径（从根到当前节点）。
     */
    public List<KnowledgeBaseEntity> findPathChain(Long kbId) {
        if (kbId == null) {
            return new ArrayList<>();
        }
        List<KnowledgeBaseEntity> chain = new ArrayList<>();
        KnowledgeBaseEntity current = knowledgeBaseMapper.selectById(kbId);
        if (current == null) {
            return chain;
        }
        KnowledgeBaseEntity self = current;
        int maxDepth = 10;
        while (current.getParentId() != null && current.getParentId() != 0L && maxDepth > 0) {
            KnowledgeBaseEntity parent = knowledgeBaseMapper.selectById(current.getParentId());
            if (parent == null) break;
            chain.add(0, parent);
            current = parent;
            maxDepth--;
        }
        // 追加当前节点自身，面包屑展示从根到当前节点的完整路径
        chain.add(self);
        return chain;
    }

    /**
     * 按 kbCode 批量查询知识库 ID（非删除状态）。
     * codes 优先于 IDs 的转换入口。
     */
    public List<Long> findIdsByCodes(List<String> kbCodes) {
        if (kbCodes == null || kbCodes.isEmpty()) {
            return new ArrayList<>();
        }
        return knowledgeBaseMapper.selectList(
                new LambdaQueryWrapper<KnowledgeBaseEntity>()
                        .in(KnowledgeBaseEntity::getKbCode, kbCodes)
                        .ne(KnowledgeBaseEntity::getStatus, "deleted")
                        .select(KnowledgeBaseEntity::getId))
                .stream()
                .map(KnowledgeBaseEntity::getId)
                .toList();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // 配额用量统计（能力 2）
    // ══════════════════════════════════════════════════════════════════════════

    /**
     * 统计某团队下的知识库数量（不含已删除）。
     *
     * @param teamId 团队 ID
     * @return 数量
     */
    public long countByTeamId(Long teamId) {
        if (teamId == null) {
            return 0L;
        }
        Long count = knowledgeBaseMapper.selectCount(
                new LambdaQueryWrapper<KnowledgeBaseEntity>()
                        .eq(KnowledgeBaseEntity::getTeamId, teamId)
                        .ne(KnowledgeBaseEntity::getStatus, "deleted"));
        return count != null ? count.longValue() : 0L;
    }

    /**
     * 取某团队下所有未删除知识库的 ID，供上传量等团队维度统计使用。
     *
     * @param teamId 团队 ID
     * @return KB ID 列表；无数据返回空列表
     */
    public List<Long> findIdsByTeamId(Long teamId) {
        if (teamId == null) {
            return new ArrayList<>();
        }
        return knowledgeBaseMapper.selectList(
                new LambdaQueryWrapper<KnowledgeBaseEntity>()
                        .eq(KnowledgeBaseEntity::getTeamId, teamId)
                        .ne(KnowledgeBaseEntity::getStatus, "deleted")
                        .select(KnowledgeBaseEntity::getId))
                .stream()
                .map(KnowledgeBaseEntity::getId)
                .toList();
    }
}
