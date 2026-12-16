package com.airag.infrastructure.mapper;

import com.airag.infrastructure.entity.UserEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** sys_user 表 Mapper。 */
@Mapper
public interface UserMapper extends BaseMapper<UserEntity> {
}
