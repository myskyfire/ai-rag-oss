package com.airag.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.airag.infrastructure.entity.ChatUserMemoryEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ChatUserMemoryMapper extends BaseMapper<ChatUserMemoryEntity> {
}
