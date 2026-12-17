package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.NotificationEntity;
import com.airag.infrastructure.mapper.NotificationMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 站内通知数据访问层。 */
@Repository
public class NotificationRepository {

    private final NotificationMapper mapper;

    public NotificationRepository(NotificationMapper mapper) {
        this.mapper = mapper;
    }

    public void save(NotificationEntity entity) {
        if (entity.getCreatedAt() == null) {
            entity.setCreatedAt(LocalDateTime.now());
        }
        if (entity.getIsRead() == null) {
            entity.setIsRead(0);
        }
        mapper.insert(entity);
    }

    /**
     * 按收件人分页（可按已读状态过滤），按创建时间倒序。
     *
     * <p>手动 count + selectList 组装 Page，不依赖 MyBatis-Plus 分页插件——本项目未注册
     * PaginationInnerInterceptor，selectPage 的 total 会恒为 0（既有状况），这里局部规避。</p>
     */
    public IPage<NotificationEntity> findPage(Long recipientId, Boolean unreadOnly, int pageNo, int pageSize) {
        LambdaQueryWrapper<NotificationEntity> q = new LambdaQueryWrapper<NotificationEntity>()
                .eq(NotificationEntity::getRecipientId, recipientId);
        if (Boolean.TRUE.equals(unreadOnly)) {
            q.eq(NotificationEntity::getIsRead, 0);
        }
        long total = mapper.selectCount(q);
        q.orderByDesc(NotificationEntity::getCreatedAt);
        long offset = (long) (Math.max(pageNo, 1) - 1) * pageSize;
        q.last("LIMIT " + offset + ", " + pageSize);
        Page<NotificationEntity> page = new Page<>(pageNo, pageSize, total, false);
        page.setRecords(mapper.selectList(q));
        return page;
    }

    /** 未读条数。 */
    public long countUnread(Long recipientId) {
        return mapper.selectCount(new LambdaQueryWrapper<NotificationEntity>()
                .eq(NotificationEntity::getRecipientId, recipientId)
                .eq(NotificationEntity::getIsRead, 0));
    }

    /** 标记单条已读（仅本人，返回影响行数）。 */
    public int markRead(Long recipientId, Long notificationId) {
        NotificationEntity entity = new NotificationEntity();
        entity.setIsRead(1);
        return mapper.update(entity, new LambdaQueryWrapper<NotificationEntity>()
                .eq(NotificationEntity::getId, notificationId)
                .eq(NotificationEntity::getRecipientId, recipientId)
                .eq(NotificationEntity::getIsRead, 0));
    }

    /** 标记本人全部已读。 */
    public int markAllRead(Long recipientId) {
        NotificationEntity entity = new NotificationEntity();
        entity.setIsRead(1);
        return mapper.update(entity, new LambdaQueryWrapper<NotificationEntity>()
                .eq(NotificationEntity::getRecipientId, recipientId)
                .eq(NotificationEntity::getIsRead, 0));
    }
}
