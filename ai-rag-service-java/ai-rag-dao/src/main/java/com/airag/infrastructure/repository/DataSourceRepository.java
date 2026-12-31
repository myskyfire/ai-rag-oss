package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.airag.infrastructure.entity.DataSourceEntity;
import com.airag.infrastructure.mapper.DataSourceMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 数据源数据访问层。只操作 Entity，不返回 VO/DTO。
 */
@Repository
public class DataSourceRepository {

    private final DataSourceMapper dataSourceMapper;

    public DataSourceRepository(DataSourceMapper dataSourceMapper) {
        this.dataSourceMapper = dataSourceMapper;
    }

    /**
     * 按知识库 ID 查询 Entity 列表。
     */
    public List<DataSourceEntity> findByKbId(Long kbId) {
        LambdaQueryWrapper<DataSourceEntity> wrapper = new LambdaQueryWrapper<DataSourceEntity>()
            .ne(DataSourceEntity::getStatus, "deleted")
            .orderByDesc(DataSourceEntity::getId);
        if (kbId != null) {
            wrapper.eq(DataSourceEntity::getKbId, kbId);
        }
        return dataSourceMapper.selectList(wrapper);
    }

    /**
     * 按 ID 查询 Entity。
     */
    public DataSourceEntity findById(Long id) {
        return dataSourceMapper.selectById(id);
    }

    /**
     * 保存数据源，返回持久化后的 Entity。
     */
    public DataSourceEntity save(DataSourceEntity entity) {
        dataSourceMapper.insert(entity);
        return entity;
    }

    /**
     * 覆盖更新数据源字段。
     */
    public DataSourceEntity update(Long id, DataSourceEntity entity) {
        entity.setId(id);
        dataSourceMapper.updateById(entity);
        return dataSourceMapper.selectById(id);
    }

    /**
     * 逻辑删除。
     */
    public void softDelete(Long id) {
        dataSourceMapper.update(null,
            new LambdaUpdateWrapper<DataSourceEntity>()
                .eq(DataSourceEntity::getId, id)
                .set(DataSourceEntity::getStatus, "deleted"));
    }

    /**
     * 查询所有启用且配置了定时轮询间隔的数据源，供定时调度器扫描。
     */
    public List<DataSourceEntity> findActiveScheduledSources() {
        return dataSourceMapper.selectList(new LambdaQueryWrapper<DataSourceEntity>()
            .eq(DataSourceEntity::getStatus, "active")
            .eq(DataSourceEntity::getSyncMode, "schedule")
            .gt(DataSourceEntity::getRefreshIntervalSec, 0)
            .orderByAsc(DataSourceEntity::getId));
    }

    /**
     * 查询所有处于启用状态的数据源，供 ACL 周期重拉调度器扫描。
     *
     * <p>不限制 {@code syncMode}：ACL 快照需要周期性回灌，与正文是否走定时轮询无关；
     * 无 ACL 能力的源（upload/manual_input 等）由调度器按连接器能力声明过滤。</p>
     */
    public List<DataSourceEntity> findActiveSources() {
        return dataSourceMapper.selectList(new LambdaQueryWrapper<DataSourceEntity>()
            .eq(DataSourceEntity::getStatus, "active")
            .orderByAsc(DataSourceEntity::getId));
    }

    /**
     * 记录最近一次同步受理时间，用于前端展示与运营核对。
     */
    public void updateLastSyncAt(Long id, LocalDateTime lastSyncAt) {
        dataSourceMapper.update(null,
            new LambdaUpdateWrapper<DataSourceEntity>()
                .eq(DataSourceEntity::getId, id)
                .set(DataSourceEntity::getLastSyncAt, lastSyncAt.toString()));
    }
}
