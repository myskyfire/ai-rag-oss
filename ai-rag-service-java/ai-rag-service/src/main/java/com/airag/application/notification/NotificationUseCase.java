package com.airag.application.notification;

import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.PageVO;
import com.airag.infrastructure.entity.NotificationEntity;
import com.airag.infrastructure.repository.NotificationRepository;
import com.baomidou.mybatisplus.core.metadata.IPage;
import java.util.List;
import org.springframework.stereotype.Component;

/** 站内通知读用例：列表/未读数/标记已读，严格按当前登录用户隔离。 */
@Component
public class NotificationUseCase {

    private final NotificationRepository repository;
    private final CurrentIdentityProvider identityProvider;

    public NotificationUseCase(NotificationRepository repository,
                               CurrentIdentityProvider identityProvider) {
        this.repository = repository;
        this.identityProvider = identityProvider;
    }

    public PageVO<NotificationVO> list(Boolean unreadOnly, int pageNo, int pageSize) {
        Long userId = currentUserId();
        IPage<NotificationEntity> page = repository.findPage(userId, unreadOnly, pageNo, pageSize);
        List<NotificationVO> list = page.getRecords().stream().map(NotificationVO::from).toList();
        return PageVO.of(pageNo, pageSize, page.getTotal(), list);
    }

    public long unreadCount() {
        return repository.countUnread(currentUserId());
    }

    /** 标记单条已读；非本人通知返回 0 行（不改他人数据）。 */
    public int markRead(Long notificationId) {
        return repository.markRead(currentUserId(), notificationId);
    }

    public int markAllRead() {
        return repository.markAllRead(currentUserId());
    }

    private Long currentUserId() {
        Long userId = identityProvider.getCurrentUserId();
        if (userId == null) {
            throw new BizException(ErrorCodes.UNAUTHORIZED, "请先登录");
        }
        return userId;
    }
}
