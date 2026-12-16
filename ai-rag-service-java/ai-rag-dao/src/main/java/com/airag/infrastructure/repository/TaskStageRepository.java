package com.airag.infrastructure.repository;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.infrastructure.entity.TaskStageEntity;
import com.airag.infrastructure.mapper.TaskStageMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;

/**
 * 任务阶段时间线数据访问层。
 *
 * <p>阶段权重用于把「阶段内进度」换算成「整体进度」，与 WeKnora 式进度条对齐：
 * queued(0) → download(5) → parse(20) → clean(30) → chunk(50) → embed(75)
 * → index(95) → finalize(100)。权重只影响展示，不改变任务状态机。</p>
 */
@Repository
public class TaskStageRepository {

    /** 阶段顺序与权重：[stageCode, stageOrder, weightPercent, 中文名] */
    private static final Object[][] STAGE_DEFS = {
            {"queued",    0,   0, "排队中"},
            {"download",  1,   5, "下载文件"},
            {"parse",     2,  20, "解析文档"},
            {"clean",     3,  30, "文本清洗"},
            {"chunk",     4,  50, "文本分块"},
            {"embed",     5,  75, "生成向量"},
            {"index",     6,  95, "写入索引"},
            {"finalize",  7, 100, "完成收尾"},
    };

    private static final Map<String, Integer> WEIGHTS = new LinkedHashMap<>();
    private static final Map<String, Integer> ORDERS = new LinkedHashMap<>();
    private static final Map<String, String> LABELS = new LinkedHashMap<>();

    static {
        for (Object[] def : STAGE_DEFS) {
            String code = (String) def[0];
            ORDERS.put(code, (Integer) def[1]);
            WEIGHTS.put(code, (Integer) def[2]);
            LABELS.put(code, (String) def[3]);
        }
    }

    private final TaskStageMapper taskStageMapper;

    public TaskStageRepository(TaskStageMapper taskStageMapper) {
        this.taskStageMapper = taskStageMapper;
    }

    public static boolean isKnownStage(String stage) {
        return stage != null && WEIGHTS.containsKey(stage);
    }

    public static String label(String stage) {
        return stage == null ? null : LABELS.getOrDefault(stage, stage);
    }

    /**
     * 换算整体进度：当前阶段权重 + 阶段内进度在其权重区间内的占比。
     * 例如 parse 权重 20、clean 权重 30，parse 跑到 50% → 25。
     */
    public static int overallProgress(String stage, int stageProgress) {
        Integer currentWeight = WEIGHTS.get(stage);
        if (currentWeight == null) {
            return 0;
        }
        Integer order = ORDERS.get(stage);
        int nextWeight = 100;
        for (Map.Entry<String, Integer> entry : ORDERS.entrySet()) {
            if (entry.getValue() > order) {
                nextWeight = WEIGHTS.getOrDefault(entry.getKey(), 100);
                break;
            }
        }
        int clamped = Math.max(0, Math.min(stageProgress, 100));
        int span = Math.max(0, nextWeight - currentWeight);
        return Math.min(100, currentWeight + span * clamped / 100);
    }

    /**
     * 上报一个阶段事件。重复上报同一阶段按 (taskCode, stage) 幂等更新。
     *
     * @param taskCode      任务编码
     * @param stage         阶段码
     * @param stageStatus   running/success/failed/skipped
     * @param progress      阶段内进度 0-100
     * @param metrics       阶段统计（块数/向量数等），可为 null
     * @param errorCode     受控错误码，可为 null
     * @param errorMessage  受控错误摘要，可为 null
     */
    public void report(String taskCode, String stage, String stageStatus, int progress,
                       Map<String, Object> metrics, String errorCode, String errorMessage) {
        if (!isKnownStage(stage)) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        TaskStageEntity entity = new TaskStageEntity();
        entity.setTaskCode(taskCode);
        entity.setStage(stage);
        entity.setStageOrder(ORDERS.get(stage));
        entity.setStageStatus(stageStatus);
        int clamped = Math.max(0, Math.min(progress, 100));
        entity.setProgress(clamped);
        entity.setOverallProgress(overallProgress(stage, clamped));
        entity.setMetricsJson(metrics == null || metrics.isEmpty() ? null : JSONUtil.toJsonStr(metrics));
        entity.setErrorCode(errorCode);
        entity.setErrorMessage(errorMessage);
        entity.setStartedAt(now);
        if ("success".equals(stageStatus) || "failed".equals(stageStatus) || "skipped".equals(stageStatus)) {
            entity.setFinishedAt(now);
            TaskStageEntity existing = taskStageMapper.findOne(taskCode, stage);
            long duration = existing != null && existing.getStartedAt() != null
                    ? Duration.between(existing.getStartedAt(), now).toMillis()
                    : 0L;
            entity.setDurationMs(Math.max(0, duration));
        }
        taskStageMapper.upsert(entity);
    }

    public List<TaskStageEntity> listByTaskCode(String taskCode) {
        return taskStageMapper.listByTaskCode(taskCode);
    }

    /** 取任务最新阶段的整体进度；无阶段记录时返回 null（回退到状态硬编码）。 */
    public Integer currentOverallProgress(String taskCode) {
        List<TaskStageEntity> stages = listByTaskCode(taskCode);
        Integer max = null;
        for (TaskStageEntity stage : stages) {
            if (stage.getOverallProgress() != null && (max == null || stage.getOverallProgress() > max)) {
                max = stage.getOverallProgress();
            }
        }
        return max;
    }

    /** 取当前处于 running 的阶段码；无则返回 null。 */
    public String currentRunningStage(String taskCode) {
        List<TaskStageEntity> stages = listByTaskCode(taskCode);
        for (TaskStageEntity stage : stages) {
            if ("running".equals(stage.getStageStatus())) {
                return stage.getStage();
            }
        }
        return null;
    }

    /**
     * 按阶段统计积压数：每个阶段当前处于 running 的任务数。
     * 补齐所有已知阶段为 0，前端展示稳定；unknown 阶段归并到"其他"。
     *
     * @return { "queued":0, "parse":3, ..., "other":1 }
     */
    public Map<String, Long> countBacklogByStage() {
        Map<String, Long> result = new LinkedHashMap<>();
        for (Object[] def : STAGE_DEFS) {
            result.put((String) def[0], 0L);
        }
        for (Map<String, Object> row : taskStageMapper.countRunningByStage()) {
            Object stageObj = row.get("stage");
            Object cntObj = row.get("cnt");
            if (stageObj == null || cntObj == null) {
                continue;
            }
            String stage = String.valueOf(stageObj);
            long cnt = cntObj instanceof Number ? ((Number) cntObj).longValue() : 0L;
            if (result.containsKey(stage)) {
                result.put(stage, cnt);
            } else {
                result.merge("other", cnt, Long::sum);
            }
        }
        result.putIfAbsent("other", 0L);
        return result;
    }

    /** 查询阶段统计 JSON（兼容前端直接展示）。 */
    public Map<String, Object> metricsAsMap(TaskStageEntity stage) {
        if (stage == null || stage.getMetricsJson() == null) {
            return null;
        }
        try {
            JSONObject obj = JSONUtil.parseObj(stage.getMetricsJson());
            return obj;
        } catch (Exception e) {
            return null;
        }
    }
}
