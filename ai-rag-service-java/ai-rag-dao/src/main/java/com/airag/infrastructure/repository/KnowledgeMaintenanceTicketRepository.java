package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.KnowledgeMaintenanceTicketEntity;
import com.airag.infrastructure.mapper.KnowledgeMaintenanceTicketMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

/** 知识维护工单数据访问层。 */
@Repository
public class KnowledgeMaintenanceTicketRepository {

    private final KnowledgeMaintenanceTicketMapper mapper;

    public KnowledgeMaintenanceTicketRepository(KnowledgeMaintenanceTicketMapper mapper) {
        this.mapper = mapper;
    }

    public KnowledgeMaintenanceTicketEntity findById(Long id) {
        return id == null ? null : mapper.selectById(id);
    }

    public KnowledgeMaintenanceTicketEntity findByDedupKey(String dedupKey) {
        if (dedupKey == null || dedupKey.isBlank()) {
            return null;
        }
        return mapper.selectOne(new LambdaQueryWrapper<KnowledgeMaintenanceTicketEntity>()
                .eq(KnowledgeMaintenanceTicketEntity::getDedupKey, dedupKey)
                .last("LIMIT 1"));
    }

    /**
     * 幂等插入：唯一键冲突时返回 null，由调用方跳过本次通知。
     *
     * <p>不依赖数据库方言的 INSERT IGNORE，靠 {@code uk_maintenance_dedup_key} 唯一键兜底。</p>
     */
    public KnowledgeMaintenanceTicketEntity insertIgnore(KnowledgeMaintenanceTicketEntity entity) {
        try {
            mapper.insert(entity);
            return entity;
        } catch (DuplicateKeyException e) {
            return null;
        } catch (RuntimeException e) {
            String msg = e.getMessage();
            if (msg != null && msg.contains("Duplicate entry")) {
                return null;
            }
            throw e;
        }
    }

    /**
     * 分页查询工单：管理员看全量，普通用户仅看自己反馈的或自己负责文档的工单。
     */
    public List<KnowledgeMaintenanceTicketEntity> findPage(Integer pageNo, Integer pageSize,
            String status, String issueType, String source, Long kbId, Long viewerId, boolean admin) {
        int page = pageNo == null || pageNo < 1 ? 1 : pageNo;
        int size = pageSize == null || pageSize < 1 ? 20 : Math.min(pageSize, 100);
        LambdaQueryWrapper<KnowledgeMaintenanceTicketEntity> wrapper =
                buildListWrapper(status, issueType, source, kbId, viewerId, admin)
                        .orderByDesc(KnowledgeMaintenanceTicketEntity::getCreatedAt)
                        .last("LIMIT " + size + " OFFSET " + (page - 1) * size);
        return mapper.selectList(wrapper);
    }

    /** 与 {@link #findPage} 同口径的总数。 */
    public long countPage(String status, String issueType, String source, Long kbId,
                          Long viewerId, boolean admin) {
        return mapper.selectCount(buildListWrapper(status, issueType, source, kbId, viewerId, admin));
    }

    private LambdaQueryWrapper<KnowledgeMaintenanceTicketEntity> buildListWrapper(
            String status, String issueType, String source, Long kbId, Long viewerId, boolean admin) {
        LambdaQueryWrapper<KnowledgeMaintenanceTicketEntity> wrapper =
                new LambdaQueryWrapper<KnowledgeMaintenanceTicketEntity>()
                .eq(isPresent(status), KnowledgeMaintenanceTicketEntity::getStatus, status)
                .eq(isPresent(issueType), KnowledgeMaintenanceTicketEntity::getIssueType, issueType)
                .eq(isPresent(source), KnowledgeMaintenanceTicketEntity::getSource, source)
                .eq(kbId != null, KnowledgeMaintenanceTicketEntity::getKbId, kbId);
        if (!admin) {
            if (viewerId == null || viewerId <= 0) {
                wrapper.eq(KnowledgeMaintenanceTicketEntity::getId, -1L);
            } else {
                Long uid = viewerId;
                wrapper.and(inner -> inner
                        .eq(KnowledgeMaintenanceTicketEntity::getReportedBy, uid)
                        .or()
                        .apply("item_id IN (SELECT id FROM kb_item WHERE owner_id = {0})", uid));
            }
        }
        return wrapper;
    }

    private static boolean isPresent(String value) {
        return value != null && !value.isBlank();
    }

    /** 人工修订后关闭工单（供运营入口调用）。 */
    public int close(Long ticketId) {
        KnowledgeMaintenanceTicketEntity update = new KnowledgeMaintenanceTicketEntity();
        update.setStatus(KnowledgeMaintenanceTicketEntity.STATUS_CLOSED);
        update.setUpdatedAt(java.time.LocalDateTime.now());
        return mapper.update(update, new LambdaQueryWrapper<KnowledgeMaintenanceTicketEntity>()
                .eq(KnowledgeMaintenanceTicketEntity::getId, ticketId)
                .eq(KnowledgeMaintenanceTicketEntity::getStatus, KnowledgeMaintenanceTicketEntity.STATUS_OPEN));
    }
}
