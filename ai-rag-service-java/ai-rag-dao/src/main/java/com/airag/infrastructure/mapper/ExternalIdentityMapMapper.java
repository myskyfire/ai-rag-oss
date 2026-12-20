package com.airag.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.airag.infrastructure.entity.ExternalIdentityMapEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 外部身份映射 Mapper（MyBatis-Plus BaseMapper）。
 *
 * @author Copilot
 * @since 2026-12-18
 */
@Mapper
public interface ExternalIdentityMapMapper extends BaseMapper<ExternalIdentityMapEntity> {
}
