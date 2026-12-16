package com.airag.infrastructure.mapper;

import com.airag.infrastructure.entity.TaskDeadLetterEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** 任务死信表 Mapper。 */
@Mapper
public interface TaskDeadLetterMapper extends BaseMapper<TaskDeadLetterEntity> {
}
