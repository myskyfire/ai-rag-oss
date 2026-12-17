package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.ItemScanReportEntity;
import com.airag.infrastructure.mapper.ItemScanReportMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 上传预审扫描报告数据访问层（V2 审批与入库解耦）。
 *
 * <p>每个 item 一份最新报告（uk_item_scan_report_item），upsert 覆盖；
 * 记录上传者对扫描问题的确认（可溯源）。</p>
 */
@Repository
public class ItemScanReportRepository {

    private final ItemScanReportMapper mapper;

    public ItemScanReportRepository(ItemScanReportMapper mapper) {
        this.mapper = mapper;
    }

    /** 保存或覆盖扫描报告（按 item_id 幂等）。 */
    public void upsert(ItemScanReportEntity report) {
        ItemScanReportEntity existing = findByItemId(report.getItemId());
        if (existing == null) {
            mapper.insert(report);
        } else {
            report.setId(existing.getId());
            mapper.updateById(report);
        }
    }

    public ItemScanReportEntity findByItemId(Long itemId) {
        if (itemId == null) {
            return null;
        }
        return mapper.selectOne(new LambdaQueryWrapper<ItemScanReportEntity>()
            .eq(ItemScanReportEntity::getItemId, itemId)
            .last("LIMIT 1"));
    }

    /** 批量查询（审批列表展示用）。 */
    public List<ItemScanReportEntity> findByItemIds(List<Long> itemIds) {
        if (itemIds == null || itemIds.isEmpty()) {
            return List.of();
        }
        return mapper.selectList(new LambdaQueryWrapper<ItemScanReportEntity>()
            .in(ItemScanReportEntity::getItemId, itemIds));
    }

    /** 记录上传者确认（continue/cancel），可溯源。 */
    public int recordConfirmation(Long itemId, Long confirmedBy, String action) {
        if (itemId == null) {
            return 0;
        }
        return mapper.update(null, new LambdaUpdateWrapper<ItemScanReportEntity>()
            .eq(ItemScanReportEntity::getItemId, itemId)
            .set(ItemScanReportEntity::getConfirmedBy, confirmedBy)
            .set(ItemScanReportEntity::getConfirmedAt, LocalDateTime.now())
            .set(ItemScanReportEntity::getConfirmAction, action));
    }
}
