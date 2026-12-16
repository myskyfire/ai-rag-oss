package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.KbAclVersionEntity;
import com.airag.infrastructure.mapper.KbAclVersionMapper;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;

/**
 * 检索缓存版本数据访问层（表 {@code kb_cache_version}）。
 *
 * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 1。</p>
 *
 * <p>两个关键约束：</p>
 * <ul>
 *   <li><b>递增必须原子</b>：见 {@link KbAclVersionMapper#insertOrIncrement}。</li>
 *   <li><b>读取不做兜底写入</b>：查不到返回 0，不插入行。否则每次检索都写一次库，
 *       把纯读链路变成读写链路，反而拖慢检索。</li>
 * </ul>
 */
@Repository
public class KbAclVersionRepository {

    /** 权限维度。 */
    public static final String SCOPE_ACL = "acl";
    /** 内容维度。 */
    public static final String SCOPE_CONTENT = "content";
    /** 全局维度占位。 */
    public static final long GLOBAL_KB_ID = 0L;

    private final KbAclVersionMapper aclVersionMapper;

    public KbAclVersionRepository(KbAclVersionMapper aclVersionMapper) {
        this.aclVersionMapper = aclVersionMapper;
    }

    /**
     * 原子递增指定维度的版本号。
     *
     * @param scope  版本维度（{@link #SCOPE_ACL} / {@link #SCOPE_CONTENT}）
     * @param userId 用户 ID；内容维度传 0
     * @param kbId   知识库 ID；0 表示全局维度
     */
    public int increment(String scope, Long userId, Long kbId) {
        long targetUser = userId == null ? 0L : userId;
        long targetKb = kbId == null ? GLOBAL_KB_ID : kbId;
        return aclVersionMapper.insertOrIncrement(scope, targetUser, targetKb, LocalDateTime.now());
    }

    /**
     * 读取单一维度的版本号。
     *
     * @return 版本号；无记录返回 0
     */
    public long getVersion(String scope, Long userId, Long kbId) {
        long targetUser = userId == null ? 0L : userId;
        long targetKb = kbId == null ? GLOBAL_KB_ID : kbId;
        KbAclVersionEntity entity = aclVersionMapper.selectOne(
                new LambdaQueryWrapper<KbAclVersionEntity>()
                        .eq(KbAclVersionEntity::getScope, scope)
                        .eq(KbAclVersionEntity::getUserId, targetUser)
                        .eq(KbAclVersionEntity::getKbId, targetKb)
                        .last("LIMIT 1"));
        return entity == null || entity.getVersion() == null ? 0L : entity.getVersion();
    }

    /**
     * 批量读取某维度下一组知识库的版本号，避免 N 次往返。
     *
     * @return kbId → version；未出现的 kbId 视为 0
     */
    public Map<Long, Long> getVersions(String scope, Long userId, Collection<Long> kbIds) {
        Map<Long, Long> result = new HashMap<>();
        if (kbIds == null || kbIds.isEmpty()) {
            return result;
        }
        long targetUser = userId == null ? 0L : userId;
        List<KbAclVersionEntity> rows = aclVersionMapper.selectList(
                new LambdaQueryWrapper<KbAclVersionEntity>()
                        .eq(KbAclVersionEntity::getScope, scope)
                        .eq(KbAclVersionEntity::getUserId, targetUser)
                        .in(KbAclVersionEntity::getKbId, kbIds));
        for (KbAclVersionEntity row : rows) {
            result.put(row.getKbId(), row.getVersion() == null ? 0L : row.getVersion());
        }
        return result;
    }
}
