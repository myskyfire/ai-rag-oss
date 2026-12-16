package com.airag.infrastructure.mapper;

import com.airag.infrastructure.entity.TeamMemberEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** sys_team_member 表 Mapper。 */
@Mapper
public interface TeamMemberMapper extends BaseMapper<TeamMemberEntity> {
}
