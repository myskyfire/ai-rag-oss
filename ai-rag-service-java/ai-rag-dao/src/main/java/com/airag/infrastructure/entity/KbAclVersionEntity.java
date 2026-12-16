package com.airag.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 检索缓存版本表实体（表名 {@code kb_cache_version}）。
 *
 * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 1「缓存键设计」。</p>
 *
 * <p>用途：作为检索缓存键上的失效维度，避免用 SCAN+DEL 清理缓存。</p>
 *
 * <p>两个维度：</p>
 * <ul>
 *   <li>{@code scope=acl}：权限维度。成员增删、角色变更时递增，键随 userId 变化。</li>
 *   <li>{@code scope=content}：内容维度。索引版本切换时递增，与用户无关（{@code userId=0}）。</li>
 * </ul>
 *
 * <p>拆成两个维度而不是合成一个：语义不同；合成后"改权限"会让内容没变的缓存一起失效，
 * 命中率无谓下降，排查时也分不清是哪类变更触发的。</p>
 *
 * <p><b>命名说明</b>：类名保留了 {@code Acl} 前缀（历史命名，最初只做权限维度），
 * 实际承载 acl + content 两种 scope，表名已正名为 {@code kb_cache_version}。
 * 重命名类需同步移动文件，在部分受限环境无法完成，故暂保留类名并在文档登记。</p>
 */
@TableName("kb_cache_version")
public class KbAclVersionEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 版本维度：acl / content */
    private String scope;

    /** 用户 ID；scope=content 时为 0 */
    private Long userId;

    /** 知识库 ID；0 表示全局维度 */
    private Long kbId;

    /** 版本号，单调递增 */
    private Long version;

    /** 最后更新时间 */
    private LocalDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getScope() {
        return scope;
    }

    public void setScope(String scope) {
        this.scope = scope;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Long getKbId() {
        return kbId;
    }

    public void setKbId(Long kbId) {
        this.kbId = kbId;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
