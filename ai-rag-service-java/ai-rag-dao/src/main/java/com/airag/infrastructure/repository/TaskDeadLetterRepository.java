package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.TaskDeadLetterEntity;
import com.airag.infrastructure.mapper.TaskDeadLetterMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 任务死信数据访问层。写死信幂等（task_code 唯一键），提供查询与手动重放标记。 */
@Repository
public class TaskDeadLetterRepository {

    private final TaskDeadLetterMapper mapper;

    public TaskDeadLetterRepository(TaskDeadLetterMapper mapper) {
        this.mapper = mapper;
    }

    /** 写死信；若同 taskCode 已存在则跳过（幂等），返回是否实际写入。 */
    public boolean recordIfAbsent(TaskDeadLetterEntity entity) {
        Long exists = mapper.selectCount(new LambdaQueryWrapper<TaskDeadLetterEntity>()
                .eq(TaskDeadLetterEntity::getTaskCode, entity.getTaskCode()));
        if (exists != null && exists > 0) {
            return false;
        }
        if (entity.getFailedAt() == null) {
            entity.setFailedAt(LocalDateTime.now());
        }
        if (entity.getFailureKind() == null) {
            entity.setFailureKind("exhausted");
        }
        if (entity.getFailCount() == null) {
            entity.setFailCount(0);
        }
        if (entity.getReplayed() == null) {
            entity.setReplayed(0);
        }
        mapper.insert(entity);
        return true;
    }

    public List<TaskDeadLetterEntity> listRecent(Long kbId, int limit) {
        LambdaQueryWrapper<TaskDeadLetterEntity> w = new LambdaQueryWrapper<TaskDeadLetterEntity>()
                .orderByDesc(TaskDeadLetterEntity::getFailedAt)
                .last("limit " + limit);
        if (kbId != null) {
            w.eq(TaskDeadLetterEntity::getKbId, kbId);
        }
        return mapper.selectList(w);
    }

    public long countUnreplayed() {
        Long n = mapper.selectCount(new LambdaQueryWrapper<TaskDeadLetterEntity>()
                .eq(TaskDeadLetterEntity::getReplayed, 0));
        return n == null ? 0 : n;
    }

    /** 标记已重放（幂等：仅未重放的更新）。 */
    public boolean markReplayed(Long id) {
        return mapper.update(null, new LambdaUpdateWrapper<TaskDeadLetterEntity>()
                .eq(TaskDeadLetterEntity::getId, id)
                .eq(TaskDeadLetterEntity::getReplayed, 0)
                .set(TaskDeadLetterEntity::getReplayed, 1)
                .set(TaskDeadLetterEntity::getReplayedAt, LocalDateTime.now())) > 0;
    }
}
