package com.airag.infrastructure.mapper;

import com.airag.infrastructure.entity.ItemScanReportEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 上传预审扫描报告 Mapper（V2 审批与入库解耦）。
 */
@Mapper
public interface ItemScanReportMapper extends BaseMapper<ItemScanReportEntity> {
}
