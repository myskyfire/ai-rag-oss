package com.airag.domain.permission.service;

import com.airag.infrastructure.repository.KbAclVersionRepository;
import java.util.Collection;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 缓存版本服务：为检索缓存提供"精确失效"信号。
 *
 * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 1。</p>
 *
 * <p><b>为什么需要它</b>：缓存键如果只包含 query 与参数，权限回收后旧键依然存在且依然命中，
 * 等于"权限已删、内容照给"，是实打实的越权。引入版本号后，权限或内容一变，
 * 下一次检索算出的键就变了，旧键自然失效，无需 SCAN+DEL。</p>
 *
 * <p><b>两个维度</b>：</p>
 * <ul>
 *   <li>{@code acl}：权限维度，权限变更（成员增删等）时递增。</li>
 *   <li>{@code content}：内容维度，索引版本切换时递增。</li>
 * </ul>
 *
 * <p><b>错误语义</b>：读版本失败返回 {@link #ERROR_VERSION}（负数），调用方据此<b>放弃缓存</b>。
 * 这一点很关键：如果失败时返回 0 并继续走缓存，权限变更期间可能命中旧缓存而越权。
 * 宁可不缓存，不可错命中。</p>
 */
@Service
public class AclVersionService {

    private static final Logger LOGGER = LoggerFactory.getLogger(AclVersionService.class);

    /** 表示版本不可知：调用方必须据此绕过缓存。 */
    public static final long ERROR_VERSION = -1L;

    private final KbAclVersionRepository versionRepository;

    public AclVersionService(KbAclVersionRepository versionRepository) {
        this.versionRepository = versionRepository;
    }

    /**
     * 读取权限维度的有效版本。
     *
     * <p>多库检索时把各库版本号加和：任一库的权限变更都会改变结果。
     * 加和理论上可能碰撞（一库 +1、另一库 -1 抵消），但版本号只增不减，故不会发生。</p>
     *
     * @param userId 用户 ID
     * @param kbIds  检索涉及的知识库；为空表示用户全局维度
     * @return 版本号；读取失败返回 {@link #ERROR_VERSION}
     */
    public long resolveAclVersion(Long userId, Collection<Long> kbIds) {
        return resolve(KbAclVersionRepository.SCOPE_ACL, userId, kbIds);
    }

    /**
     * 读取内容维度的有效版本（与用户无关）。
     *
     * @param kbIds 检索涉及的知识库；为空表示全局维度
     * @return 版本号；读取失败返回 {@link #ERROR_VERSION}
     */
    public long resolveContentVersion(Collection<Long> kbIds) {
        return resolve(KbAclVersionRepository.SCOPE_CONTENT, 0L, kbIds);
    }

    private long resolve(String scope, Long userId, Collection<Long> kbIds) {
        try {
            if (kbIds == null || kbIds.isEmpty()) {
                return versionRepository.getVersion(scope, userId, KbAclVersionRepository.GLOBAL_KB_ID);
            }
            Map<Long, Long> versions = versionRepository.getVersions(scope, userId, kbIds);
            long sum = versionRepository.getVersion(scope, userId, KbAclVersionRepository.GLOBAL_KB_ID);
            for (Long kbId : kbIds) {
                Long v = versions.get(kbId);
                if (v != null) {
                    sum += v;
                }
            }
            return sum;
        } catch (Exception e) {
            LOGGER.warn("【缓存版本】读取失败，本次检索必须绕过缓存 | scope={} | userId={} | error={}",
                    scope, userId, e.getClass().getSimpleName());
            return ERROR_VERSION;
        }
    }

    /**
     * 递增权限版本，使该用户在相关知识库上的检索缓存失效。
     *
     * <p>失败只记日志：递增失败最多让缓存多存活一个 TTL，不能让权限变更本身失败。</p>
     *
     * @param userId 用户 ID
     * @param kbId   知识库 ID；null 表示用户全局维度
     */
    public void bumpAcl(Long userId, Long kbId) {
        bump(KbAclVersionRepository.SCOPE_ACL, userId, kbId);
    }

    /**
     * 全局递增权限版本，使该知识库上<b>所有用户</b>的检索缓存失效。
     *
     * <p>用于 ACL 规则变更：一条 deny/allow 规则可能同时命中团队内多个用户，
     * 逐个 bump 既不现实也容易漏。全局维度（userId=0）已被
     * {@link #resolveAclVersion(Long, java.util.Collection)} 计入版本和，因此一次
     * 全局递增即可让所有用户的缓存键变化。</p>
     */
    public void bumpAclGlobal(Long kbId) {
        bump(KbAclVersionRepository.SCOPE_ACL, null, kbId);
    }

    /**
     * 递增内容版本，使该知识库的检索缓存失效（索引版本切换、文档增删时调用）。
     *
     * @param kbId 知识库 ID；null 表示全局维度
     */
    public void bumpContent(Long kbId) {
        bump(KbAclVersionRepository.SCOPE_CONTENT, 0L, kbId);
    }

    private void bump(String scope, Long userId, Long kbId) {
        try {
            versionRepository.increment(scope, userId, kbId);
            LOGGER.info("【缓存版本】已递增，相关检索缓存失效 | scope={} | userId={} | kbId={}",
                    scope, userId, kbId);
        } catch (Exception e) {
            LOGGER.warn("【缓存版本】递增失败 | scope={} | userId={} | kbId={} | error={}",
                    scope, userId, kbId, e.getClass().getSimpleName());
        }
    }

    /** 判断版本值是否可用于构造缓存键；负数表示不可用。 */
    public static boolean isUsable(long version) {
        return version >= 0L;
    }
}
