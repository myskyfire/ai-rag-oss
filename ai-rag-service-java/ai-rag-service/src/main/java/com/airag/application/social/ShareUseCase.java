package com.airag.application.social;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.ShareEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.ShareRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 文档分享外链（P2-14 可运行骨架）。
 *
 * <p>默认关闭（{@code rag.share.enabled=false}）：关闭时创建/读取均拒绝。
 * token 为随机 UUID（不可枚举）；读取校验过期与撤销；仅创建者可撤销。</p>
 *
 * <p>骨架边界：仅只读分享，且读取外链时仍要求登录态与 KB 可见性——
 * 真正的"免登录外链"涉及公开访问令牌体系与越权面，属产品决策，不在本骨架范围。</p>
 */
@Component
public class ShareUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(ShareUseCase.class);

    @Value("${rag.share.enabled:false}")
    private boolean enabled = false;

    /** 外链默认有效期（小时）；<=0 表示不过期。 */
    @Value("${rag.share.ttl-hours:72}")
    private long ttlHours = 72;

    private final ShareRepository repository;
    private final KnowledgeItemRepository itemRepository;

    public ShareUseCase(ShareRepository repository, KnowledgeItemRepository itemRepository) {
        this.repository = repository;
        this.itemRepository = itemRepository;
    }

    public boolean isEnabled() { return enabled; }

    /** 创建分享外链，返回 shareToken。 */
    public ShareEntity create(Long itemId, Long ttlHoursOverride) {
        requireEnabled();
        Long creator = requireUserId();
        KnowledgeItemEntity item = itemRepository.findById(itemId);
        if (item == null || (item.getIsDeleted() != null && item.getIsDeleted() == 1)) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "知识条目不存在");
        }
        if (!PermissionHelper.isAdmin()
                && !creator.equals(item.getOwnerId())
                && !String.valueOf(creator).equals(item.getSteward())) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅条目 owner/steward 或管理员可分享");
        }
        ShareEntity share = new ShareEntity();
        share.setShareToken(UUID.randomUUID().toString().replace("-", ""));
        share.setItemId(itemId);
        share.setKbId(item.getKbId());
        share.setCreatedBy(creator);
        share.setPermission("read");
        long ttl = ttlHoursOverride != null ? ttlHoursOverride : ttlHours;
        if (ttl > 0) {
            share.setExpiresAt(LocalDateTime.now().plusHours(ttl));
        }
        repository.save(share);
        LOGGER.info("【分享】外链已创建 | itemId={} | creator={} | ttlHours={}", itemId, creator, ttl);
        return share;
    }

    /** 按 token 读取分享（校验撤销与过期），返回被分享条目。 */
    public KnowledgeItemEntity resolve(String token) {
        requireEnabled();
        if (token == null || token.isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "shareToken 不能为空");
        }
        requireUserId(); // 骨架：仍需登录态，避免开放免登录访问面
        ShareEntity share = repository.findByToken(token);
        if (share == null || Boolean.TRUE.equals(share.getRevoked())) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "分享链接不存在或已撤销");
        }
        if (share.getExpiresAt() != null && LocalDateTime.now().isAfter(share.getExpiresAt())) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "分享链接已过期");
        }
        KnowledgeItemEntity item = itemRepository.findById(share.getItemId());
        if (item == null || (item.getIsDeleted() != null && item.getIsDeleted() == 1)) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "被分享的文档已不存在");
        }
        return item;
    }

    /** 撤销外链（仅创建者；按 id + createdBy 条件更新，非创建者影响 0 行）。 */
    public void revoke(Long shareId) {
        requireEnabled();
        Long userId = requireUserId();
        repository.revoke(shareId, userId);
        LOGGER.info("【分享】撤销请求 | shareId={} | userId={}", shareId, userId);
    }

    public java.util.List<ShareEntity> listByItem(Long itemId) {
        requireEnabled();
        return repository.listByItem(itemId);
    }

    private void requireEnabled() {
        if (!enabled) {
            throw new BizException(ErrorCodes.FORBIDDEN, "文档分享功能未启用");
        }
    }

    private Long requireUserId() {
        Long userId = PermissionHelper.getCurrentUserId();
        if (userId == null) {
            throw new BizException(ErrorCodes.UNAUTHORIZED, "未登录");
        }
        return userId;
    }
}
