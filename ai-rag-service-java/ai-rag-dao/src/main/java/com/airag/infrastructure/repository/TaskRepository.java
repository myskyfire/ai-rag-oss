package com.airag.infrastructure.repository;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.domain.enums.SourceType;
import com.airag.domain.enums.TaskStatus;
import com.airag.domain.enums.TaskType;
import com.airag.infrastructure.entity.TaskEntity;
import com.airag.infrastructure.mapper.TaskMapper;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;

/**
 * 任务数据访问层。只操作 Entity，不返回 VO/DTO。
 */
@Repository
public class TaskRepository {

    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final TaskMapper taskMapper;

    public TaskRepository(TaskMapper taskMapper) {
        this.taskMapper = taskMapper;
    }

    // ==================== 查询 ====================

    /**
     * 按 ID 查询。
     */
    public TaskEntity findById(Long taskId) {
        return taskMapper.selectById(taskId);
    }

    /**
     * 按 taskCode 查询。
     */
    public TaskEntity findByCode(String taskCode) {
        return taskMapper.selectOne(
            new LambdaQueryWrapper<TaskEntity>().eq(TaskEntity::getTaskCode, taskCode).last("limit 1"));
    }

    /**
     * 按 itemId 查询全部任务。
     */
    public List<TaskEntity> findByItemId(Long itemId) {
        return taskMapper.selectList(
            new LambdaQueryWrapper<TaskEntity>()
                .eq(TaskEntity::getItemId, itemId)
                .orderByAsc(TaskEntity::getId));
    }

    /**
     * 某条目是否已有处于未终结状态（pending/processing）的指定类型任务。
     * 用于旁路任务派生的幂等控制，避免同一条目重复入队。
     */
    public boolean existsActiveByItemAndType(Long itemId, TaskType taskType) {
        if (itemId == null || taskType == null) {
            return false;
        }
        Long cnt = taskMapper.selectCount(
            new LambdaQueryWrapper<TaskEntity>()
                .eq(TaskEntity::getItemId, itemId)
                .eq(TaskEntity::getTaskType, taskType)
                .in(TaskEntity::getTaskStatus, TaskStatus.PENDING, TaskStatus.PROCESSING));
        return cnt != null && cnt > 0;
    }

    /**
     * 查询最新 20 条任务。
     */
    public List<TaskEntity> findLatest() {
        return taskMapper.selectList(
            new LambdaQueryWrapper<TaskEntity>().orderByDesc(TaskEntity::getId).last("limit 20"));
    }

    /**
     * 多条件筛选任务列表（MyBatis-Plus 分页）。
     */
    public Page<TaskEntity> selectPageByFilter(Long itemId, String taskStatus,
                                                String taskType, String sourceType,
                                                String createdAtStart, String createdAtEnd,
                                                int pageNo, int pageSize) {
        // 项目未注册 MyBatis-Plus 分页插件：selectPage 既不查 count 也不加 LIMIT，
        // 会返回全部记录且 total=0。这里改为显式 count + SELECT ... LIMIT/OFFSET 手动分页。
        LambdaQueryWrapper<TaskEntity> countWrapper = buildFilterWrapper(
                itemId, taskStatus, taskType, sourceType, createdAtStart, createdAtEnd);
        Long count = taskMapper.selectCount(countWrapper);
        long total = count == null ? 0L : count;

        int safePageNo = Math.max(1, pageNo);
        int safePageSize = Math.max(1, Math.min(pageSize, 200));
        long offset = (long) (safePageNo - 1) * safePageSize;
        LambdaQueryWrapper<TaskEntity> pageWrapper = buildFilterWrapper(
                itemId, taskStatus, taskType, sourceType, createdAtStart, createdAtEnd)
                .last("LIMIT " + offset + ", " + safePageSize);
        List<TaskEntity> records = taskMapper.selectList(pageWrapper);

        Page<TaskEntity> page = new Page<>(safePageNo, safePageSize, total);
        page.setRecords(records);
        page.setTotal(total);
        return page;
    }

    private LambdaQueryWrapper<TaskEntity> buildFilterWrapper(Long itemId, String taskStatus,
                                                               String taskType, String sourceType,
                                                               String createdAtStart, String createdAtEnd) {
        LambdaQueryWrapper<TaskEntity> wrapper = new LambdaQueryWrapper<TaskEntity>()
                .orderByDesc(TaskEntity::getId);
        if (itemId != null) {
            wrapper.eq(TaskEntity::getItemId, itemId);
        }
        if (taskStatus != null && !taskStatus.isEmpty()) {
            wrapper.eq(TaskEntity::getTaskStatus, TaskStatus.fromCode(taskStatus));
        }
        if (taskType != null && !taskType.isEmpty()) {
            wrapper.eq(TaskEntity::getTaskType, TaskType.fromCode(taskType));
        }
        if (sourceType != null && !sourceType.isEmpty()) {
            // 开放化：按字符串 code 过滤，兼容内置枚举与扩展连接器自定义类型
            wrapper.eq(TaskEntity::getSourceType, sourceType);
        }
        if (createdAtStart != null && !createdAtStart.isEmpty()) {
            wrapper.ge(TaskEntity::getCreatedAt, LocalDateTime.parse(createdAtStart, DT_FMT));
        }
        if (createdAtEnd != null && !createdAtEnd.isEmpty()) {
            wrapper.le(TaskEntity::getCreatedAt, LocalDateTime.parse(createdAtEnd, DT_FMT));
        }
        return wrapper;
    }

    /**
     * item 是否有活跃任务。
     */
    public boolean hasActiveTaskForItem(Long itemId) {
        Long count = taskMapper.selectCount(
            new LambdaQueryWrapper<TaskEntity>()
                .eq(TaskEntity::getItemId, itemId)
                .in(TaskEntity::getTaskStatus, TaskStatus.PENDING, TaskStatus.PROCESSING));
        return count != null && count > 0;
    }

    /**
     * 查询 item 的最新一条任务。
     */
    public TaskEntity findLatestTaskForItem(Long itemId) {
        return taskMapper.selectOne(
            new LambdaQueryWrapper<TaskEntity>()
                .eq(TaskEntity::getItemId, itemId)
                .orderByDesc(TaskEntity::getCreatedAt)
                .last("limit 1"));
    }

    // ==================== 写入 ====================

    /**
     * 保存任务（无 payload）。
     */
    public TaskEntity saveTask(String taskCode, TaskType taskType, TaskStatus taskStatus,
                                Long itemId, Long fileId, SourceType sourceType) {
        return saveTask(taskCode, taskType, taskStatus, itemId, fileId, sourceType, null);
    }

    /**
     * 保存任务（带 payload）。
     */
    public TaskEntity saveTask(String taskCode, TaskType taskType, TaskStatus taskStatus,
                                Long itemId, Long fileId, SourceType sourceType, String payload) {
        return saveTask(taskCode, taskType, taskStatus, itemId, fileId,
            sourceType == null ? null : sourceType.getCode(), payload);
    }

    /**
     * 保存任务（带 payload，开放字符串 sourceType）：扩展连接器自定义 type 走此重载。
     */
    public TaskEntity saveTask(String taskCode, TaskType taskType, TaskStatus taskStatus,
                                Long itemId, Long fileId, String sourceType, String payload) {
        TaskEntity entity = new TaskEntity();
        entity.setTaskCode(taskCode);
        entity.setTaskType(taskType);
        entity.setItemId(itemId);
        entity.setFileId(fileId);
        entity.setSourceType(sourceType);
        entity.setTriggerType("manual");
        entity.setTaskStatus(taskStatus);
        entity.setRetryCount(0);
        entity.setMaxRetryCount(3);
        entity.setDispatchVersion(0);
        if (payload != null) {
            entity.setPayload(payload);
        }
        taskMapper.insert(entity);
        return entity;
    }

    /**
     * 更新任务结果（成功/失败）。
     *
     * <p>仅更新任务状态和失败信息，不覆盖任务创建时的 payload。
     * payload 保存 targetVersion、sourceRef、objectKey 等编排上下文，
     * 供重试和索引版本切换继续使用。</p>
     */
    public TaskEntity updateTaskResult(String taskCode, TaskStatus taskStatus, Map<String, Object> resultDetail) {
        TaskEntity existing = findByCode(taskCode);
        if (existing == null) {
            return null;
        }
        String errMsg = null;
        String errCode = null;
        if (taskStatus != TaskStatus.SUCCESS && resultDetail != null) {
            // 优先取结构化的 errorSummary / errorCode，避免把整个 map 塞进错误信息
            Object summary = firstNonNull(resultDetail, "errorSummary", "error", "message");
            errMsg = String.valueOf(summary == null ? resultDetail : summary);
            errMsg = errMsg.length() > 500 ? errMsg.substring(0, 500) : errMsg;
            Object code = firstNonNull(resultDetail, "errorCode", "code");
            if (code != null) {
                errCode = String.valueOf(code);
                if (errCode.length() > 64) {
                    errCode = errCode.substring(0, 64);
                }
            }
        }
        taskMapper.update(null,
            new LambdaUpdateWrapper<TaskEntity>()
                .eq(TaskEntity::getTaskCode, taskCode)
                .set(TaskEntity::getTaskStatus, taskStatus)
                .set(TaskEntity::getErrorMessage, errMsg)
                .set(TaskEntity::getErrorCode, errCode)
                .set(TaskEntity::getFinishedAt, LocalDateTime.now()));
        return findByCode(taskCode);
    }

    /**
     * 重置任务为待重试状态：递增重试计数、清空错误与终态时间、解除忽略。
     *
     * <p>递增 retry_count 是关键——自动重试依赖 retry_count &lt; max 判定，
     * 若不加计数会导致失败任务被无限重试、状态在 failed/pending 之间反复跳变。</p>
     */
    public void resetToRetry(String taskCode) {
        taskMapper.update(null,
            new LambdaUpdateWrapper<TaskEntity>()
                .eq(TaskEntity::getTaskCode, taskCode)
                .set(TaskEntity::getTaskStatus, TaskStatus.PENDING)
                .set(TaskEntity::getErrorCode, null)
                .set(TaskEntity::getErrorMessage, null)
                .set(TaskEntity::getFinishedAt, null)
                .set(TaskEntity::getNextRetryTime, null)
                .setSql("retry_count = IFNULL(retry_count, 0) + 1"));
    }

    /**
     * 标记任务为已忽略（仅 failed/ignored 状态可操作，幂等）。
     * 被忽略的任务不再进入自动重试，也不计入失败告警。
     */
    public int markIgnored(String taskCode) {
        return taskMapper.update(null,
            new LambdaUpdateWrapper<TaskEntity>()
                .eq(TaskEntity::getTaskCode, taskCode)
                .in(TaskEntity::getTaskStatus, TaskStatus.FAILED, TaskStatus.IGNORED)
                .set(TaskEntity::getTaskStatus, TaskStatus.IGNORED)
                .set(TaskEntity::getFinishedAt, LocalDateTime.now()));
    }

    /** 从 map 中取第一个非空值。 */
    private static Object firstNonNull(Map<String, Object> map, String... keys) {
        for (String key : keys) {
            Object value = map.get(key);
            if (value != null && !(value instanceof String && ((String) value).isBlank())) {
                return value;
            }
        }
        return null;
    }

    /**
     * 取消任务（仅 pending/processing 状态可取消）。
     */
    public int cancelTask(String taskCode) {
        return taskMapper.update(null,
            new LambdaUpdateWrapper<TaskEntity>()
                .eq(TaskEntity::getTaskCode, taskCode)
                .in(TaskEntity::getTaskStatus, TaskStatus.PENDING, TaskStatus.PROCESSING)
                .set(TaskEntity::getTaskStatus, TaskStatus.CANCELLED));
    }

    // ==================== 特殊任务创建 ====================

    /**
     * 创建同步任务。
     */
    public TaskEntity createSyncTask(Long dataSourceId, String dataSourceType, Long kbId,
                                      Map<String, Object> syncPayload) {
        String taskCode = "TASK_SYNC_" + dataSourceId + "_"
            + cn.hutool.core.util.IdUtil.fastSimpleUUID().substring(0, 8).toUpperCase();
        JSONObject payload = JSONUtil.createObj();
        if (syncPayload != null) {
            syncPayload.forEach(payload::set);
        }
        payload.set("sourceType", dataSourceType);
        payload.set("dataSourceId", dataSourceId);
        payload.set("kbId", kbId);
        // 开放化：同步任务按字符串 type 落库，不再要求 dataSourceType 属于内置枚举
        return saveTask(taskCode, TaskType.SYNC, TaskStatus.PENDING, dataSourceId, kbId,
            dataSourceType, payload.toString());
    }

    /**
     * 按数据源查同步任务。
     */
    public List<TaskEntity> findSyncTasksBySourceId(Long dataSourceId) {
        return taskMapper.selectList(
            new LambdaQueryWrapper<TaskEntity>()
                .eq(TaskEntity::getTaskType, TaskType.SYNC)
                .eq(TaskEntity::getItemId, dataSourceId)
                .orderByDesc(TaskEntity::getId)
                .last("limit 50"));
    }

    /**
     * 创建 reindex 任务。
     */
    public TaskEntity createReindexTask(Long itemId, Long fileId, Long kbId, String configJson) {
        return createReindexTask(itemId, fileId, kbId, configJson, null);
    }

    /**
     * 创建 reindex 任务，并在可用时传递条目的稳定 sourceRef。
     */
    public TaskEntity createReindexTask(Long itemId, Long fileId, Long kbId, String configJson,
                                        String sourceRef) {
        String taskCode = "reindex-" + itemId + "-" + System.currentTimeMillis();
        String targetVersion = String.valueOf(System.currentTimeMillis());
        var payload = JSONUtil.createObj()
            .set("itemId", itemId)
            .set("kbId", kbId)
            .set("targetVersion", targetVersion);
        if (sourceRef != null && !sourceRef.isBlank()) {
            payload.set("sourceRef", sourceRef);
        }
        if (configJson != null && !configJson.isBlank() && !"{}".equals(configJson)) {
            payload.set("configSnapshot", JSONUtil.parseObj(configJson));
        }
        return saveTask(taskCode, TaskType.REINDEX, TaskStatus.PENDING, itemId, fileId,
            SourceType.UPLOAD, payload.toString());
    }

    /**
     * 创建 reembed 任务。
     */
    public TaskEntity createReembedTask(Long itemId, Long kbId, String configJson) {
        String taskCode = "reembed-" + itemId + "-" + System.currentTimeMillis();
        var payload = JSONUtil.createObj()
            .set("itemId", itemId)
            .set("kbId", kbId)
            .set("fromChunks", true);
        if (configJson != null && !configJson.isBlank() && !"{}".equals(configJson)) {
            payload.set("configSnapshot", JSONUtil.parseObj(configJson));
        }
        return saveTask(taskCode, TaskType.REEMBED, TaskStatus.PENDING, itemId, null,
            SourceType.UPLOAD, payload.toString());
    }

    /**
     * 创建删除索引任务。
     *
     * @param vectorIds 向量索引删除标识（Qdrant/OpenSearch 的 chunk_id 字段）
     * @param chunkIds  Neo4j 图删除标识（Chunk.chunk_id，与向量索引标识可能不同）
     */
    public TaskEntity createDeleteIndexTask(Long itemId, Long fileId, List<String> vectorIds, List<String> chunkIds) {
        String taskCode = "delete_index-" + itemId + "-" + System.currentTimeMillis();
        String payload = JSONUtil.createObj()
            .set("itemId", itemId)
            .set("vectorIds", vectorIds)
            .set("chunkIds", chunkIds)
            .toString();
        return saveTask(taskCode, TaskType.DELETE_INDEX, TaskStatus.PENDING, itemId, fileId,
            SourceType.UPLOAD, payload);
    }

    // ==================== 补偿调度 ====================

    /**
     * 统计各任务状态的数量（用于任务聚合仪表盘）。
     *
     * @return task_status → 数量，缺失的状态不出现
     */
    public Map<TaskStatus, Long> countByStatus() {
        List<TaskEntity> all = taskMapper.selectList(
            new LambdaQueryWrapper<TaskEntity>().select(
                TaskEntity::getTaskStatus));
        Map<TaskStatus, Long> counts = new java.util.HashMap<>();
        for (TaskEntity e : all) {
            if (e.getTaskStatus() != null) {
                counts.merge(e.getTaskStatus(), 1L, Long::sum);
            }
        }
        return counts;
    }

    /**
     * 查询超期未处理的 pending 任务。
     */
    public List<TaskEntity> findStalePendingTasks(LocalDateTime createdBefore) {
        return taskMapper.selectList(
            new LambdaQueryWrapper<TaskEntity>()
                .eq(TaskEntity::getTaskStatus, TaskStatus.PENDING)
                .le(TaskEntity::getCreatedAt, createdBefore)
                .orderByAsc(TaskEntity::getCreatedAt)
                .last("limit 20"));
    }

    /**
     * 查询超期未完成的 processing 任务。
     */
    public List<TaskEntity> findStaleProcessingTasks(LocalDateTime startedBefore) {
        return taskMapper.selectList(
            new LambdaQueryWrapper<TaskEntity>()
                .eq(TaskEntity::getTaskStatus, TaskStatus.PROCESSING)
                .le(TaskEntity::getStartedAt, startedBefore)
                .orderByAsc(TaskEntity::getStartedAt)
                .last("limit 20"));
    }

    /**
     * 查询超期 processing + 未超重试上限。
     */
    public List<TaskEntity> findStaleProcessingTasks(LocalDateTime startedBefore, int maxRetryCount) {
        return taskMapper.selectList(
            new LambdaQueryWrapper<TaskEntity>()
                .eq(TaskEntity::getTaskStatus, TaskStatus.PROCESSING)
                .le(TaskEntity::getStartedAt, startedBefore)
                .lt(TaskEntity::getRetryCount, maxRetryCount)
                .orderByAsc(TaskEntity::getStartedAt)
                .last("limit 20"));
    }

    /**
     * 标记为 processing（乐观锁）。
     */
    public int markTaskProcessing(String taskCode) {
        return taskMapper.update(null,
            new LambdaUpdateWrapper<TaskEntity>()
                .eq(TaskEntity::getTaskCode, taskCode)
                .eq(TaskEntity::getTaskStatus, TaskStatus.PENDING)
                .set(TaskEntity::getTaskStatus, TaskStatus.PROCESSING)
                .set(TaskEntity::getStartedAt, LocalDateTime.now()));
    }

    /**
     * 标记为 failed。
     */
    public void markTaskFailed(String taskCode, String errorCode, String errorMessage) {
        taskMapper.update(null,
            new LambdaUpdateWrapper<TaskEntity>()
                .eq(TaskEntity::getTaskCode, taskCode)
                .set(TaskEntity::getTaskStatus, TaskStatus.FAILED)
                .set(TaskEntity::getErrorCode, errorCode)
                .set(TaskEntity::getErrorMessage, errorMessage)
                .set(TaskEntity::getFinishedAt, LocalDateTime.now()));
    }

    /**
     * 标记为 completed。
     */
    public void markTaskCompleted(String taskCode) {
        taskMapper.update(null,
            new LambdaUpdateWrapper<TaskEntity>()
                .eq(TaskEntity::getTaskCode, taskCode)
                .set(TaskEntity::getTaskStatus, TaskStatus.SUCCESS)
                .set(TaskEntity::getErrorCode, null)
                .set(TaskEntity::getErrorMessage, null)
                .set(TaskEntity::getFinishedAt, LocalDateTime.now()));
    }

    /**
     * 查询可重试的 failed 任务。
     */
    public List<TaskEntity> findRetryableFailedTasks(int maxRetryCount, int limit) {
        return taskMapper.selectList(
            new LambdaQueryWrapper<TaskEntity>()
                .eq(TaskEntity::getTaskStatus, TaskStatus.FAILED)
                .lt(TaskEntity::getRetryCount, maxRetryCount)
                .le(TaskEntity::getNextRetryTime, LocalDateTime.now())
                .orderByAsc(TaskEntity::getCreatedAt)
                .last("limit " + limit));
    }

    /**
     * 查询最终失败、需要落死信的 failed 任务：
     * 重试次数耗尽（retry_count >= max_retry_count）或永久失败错误码。
     * 供死信清扫定时器写 kb_task_dead_letter。写死信幂等，扫到已存在的会被 recordIfAbsent 跳过。
     */
    public List<TaskEntity> findFailedTasksNeedingDeadLetter(java.util.Set<String> permanentErrorCodes, int limit) {
        java.util.Collection<String> codes = permanentErrorCodes == null || permanentErrorCodes.isEmpty()
                ? java.util.List.of("__none__") : permanentErrorCodes;
        return taskMapper.selectList(
            new LambdaQueryWrapper<TaskEntity>()
                .eq(TaskEntity::getTaskStatus, TaskStatus.FAILED)
                .and(w -> w.apply("retry_count >= max_retry_count")
                           .or()
                           .in(TaskEntity::getErrorCode, codes))
                .orderByAsc(TaskEntity::getCreatedAt)
                .last("limit " + limit));
    }

    /**
     * 待补偿数量（占位）。
     */
    public int countPendingCompensations() {
        return 0;
    }

    /**
     * 待补偿列表（占位）。
     */
    public List<Map<String, Object>> findPendingCompensations(int limit) {
        return new ArrayList<>();
    }
}
