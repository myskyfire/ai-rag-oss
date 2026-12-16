package com.airag.application.social;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.PageVO;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.FavoriteEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.FavoriteRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 用户收藏（P2-14 可运行骨架）。
 *
 * <p>身份取登录上下文，不信任 body。收藏前校验条目存在且未删除；toggle 幂等。</p>
 */
@Component
public class FavoriteUseCase {

    private final FavoriteRepository repository;
    private final KnowledgeItemRepository itemRepository;

    public FavoriteUseCase(FavoriteRepository repository, KnowledgeItemRepository itemRepository) {
        this.repository = repository;
        this.itemRepository = itemRepository;
    }

    /** 切换收藏，返回当前是否已收藏。 */
    public boolean toggle(Long itemId) {
        Long userId = requireUserId();
        KnowledgeItemEntity item = itemRepository.findById(itemId);
        if (item == null || (item.getIsDeleted() != null && item.getIsDeleted() == 1)) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "知识条目不存在");
        }
        if (repository.exists(userId, itemId)) {
            repository.remove(userId, itemId);
            return false;
        }
        FavoriteEntity entity = new FavoriteEntity();
        entity.setUserId(userId);
        entity.setItemId(itemId);
        entity.setKbId(item.getKbId());
        repository.add(entity);
        return true;
    }

    public boolean isFavorited(Long itemId) {
        return repository.exists(requireUserId(), itemId);
    }

    public PageVO<FavoriteEntity> list(Long kbId, int pageNo, int pageSize) {
        Long userId = requireUserId();
        List<FavoriteEntity> rows = repository.listByUser(userId, kbId, pageNo, pageSize);
        long total = repository.countByUser(userId, kbId);
        return PageVO.of(pageNo, pageSize, total, rows);
    }

    private Long requireUserId() {
        Long userId = PermissionHelper.getCurrentUserId();
        if (userId == null) {
            throw new BizException(ErrorCodes.UNAUTHORIZED, "未登录");
        }
        return userId;
    }
}
