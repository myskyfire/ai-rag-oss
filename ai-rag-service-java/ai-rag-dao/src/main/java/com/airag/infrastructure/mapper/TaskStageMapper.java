package com.airag.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.airag.infrastructure.entity.TaskStageEntity;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface TaskStageMapper extends BaseMapper<TaskStageEntity> {

    /**
     * 幂等 upsert：同一 (task_code, stage) 重复上报时只更新进度与结果。
     * started_at 取首次上报时间，不随重复上报刷新。
     */
    @Insert("INSERT INTO kb_task_stage "
            + "(task_code, stage, stage_order, stage_status, progress, overall_progress, "
            + " metrics_json, error_code, error_message, started_at, finished_at, duration_ms) "
            + "VALUES (#{s.taskCode}, #{s.stage}, #{s.stageOrder}, #{s.stageStatus}, #{s.progress}, #{s.overallProgress}, "
            + " #{s.metricsJson}, #{s.errorCode}, #{s.errorMessage}, #{s.startedAt}, #{s.finishedAt}, #{s.durationMs}) "
            + "ON DUPLICATE KEY UPDATE "
            + " stage_status = VALUES(stage_status), "
            + " progress = GREATEST(progress, VALUES(progress)), "
            + " overall_progress = GREATEST(overall_progress, VALUES(overall_progress)), "
            + " metrics_json = COALESCE(VALUES(metrics_json), metrics_json), "
            + " error_code = COALESCE(VALUES(error_code), error_code), "
            + " error_message = COALESCE(VALUES(error_message), error_message), "
            + " finished_at = COALESCE(VALUES(finished_at), finished_at), "
            + " duration_ms = COALESCE(VALUES(duration_ms), duration_ms)")
    int upsert(@Param("s") TaskStageEntity stage);

    @Select("SELECT * FROM kb_task_stage WHERE task_code = #{taskCode} ORDER BY stage_order ASC, id ASC")
    List<TaskStageEntity> listByTaskCode(@Param("taskCode") String taskCode);

    @Select("SELECT * FROM kb_task_stage WHERE task_code = #{taskCode} AND stage = #{stage} LIMIT 1")
    TaskStageEntity findOne(@Param("taskCode") String taskCode, @Param("stage") String stage);

    /**
     * 按阶段统计积压数：当前处于 running 的阶段各有多少个任务。
     * 只统计仍在执行的任务，回答"现在卡在解析还是富化"。
     */
    @Select("SELECT stage AS stage, COUNT(*) AS cnt FROM kb_task_stage "
            + "WHERE stage_status = 'running' GROUP BY stage")
    List<Map<String, Object>> countRunningByStage();
}
