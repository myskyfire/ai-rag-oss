package com.airag.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.airag.infrastructure.entity.KbAclVersionEntity;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface KbAclVersionMapper extends BaseMapper<KbAclVersionEntity> {

    /**
     * 原子递增版本号：行不存在时插入 1，存在时原值 +1。
     *
     * <p>为什么用单条 {@code INSERT ... ON DUPLICATE KEY UPDATE} 而不是"先查再改"：
     * 并发权限变更（例如同时移除两个成员）下，读-改-写会丢更新，导致版本号回退、
     * 旧缓存复活——这正是缓存失效最危险的一类 bug，且难以复现。</p>
     *
     * @param scope 版本维度：acl / content
     * @return 1 表示插入，2 表示更新（MySQL 语义）
     */
    @Insert("INSERT INTO kb_cache_version (scope, user_id, kb_id, version, updated_at) "
            + "VALUES (#{scope}, #{userId}, #{kbId}, 1, #{now}) "
            + "ON DUPLICATE KEY UPDATE version = version + 1, updated_at = #{now}")
    int insertOrIncrement(@Param("scope") String scope,
                          @Param("userId") Long userId,
                          @Param("kbId") Long kbId,
                          @Param("now") LocalDateTime now);
}
