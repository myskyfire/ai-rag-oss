package com.airag.domain.item.service;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.domain.item.vo.ItemVersionVO;
import com.airag.domain.item.vo.KnowledgeItemDetailVO;
import com.airag.infrastructure.entity.FileAssetEntity;
import com.airag.infrastructure.entity.ItemVersionEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Entity → VO 转换工具。Repository 返回 Entity，由领域服务层负责映射。
 *
 * @author Copilot
 * @since 2026-07-01
 */
public final class KnowledgeItemConverter {

    private KnowledgeItemConverter() {
    }

    /**
     * KnowledgeItemEntity + FileAssetEntity → KnowledgeItemDetailVO。
     */
    public static KnowledgeItemDetailVO toDetail(KnowledgeItemEntity entity, FileAssetEntity fileAsset) {
        KnowledgeItemDetailVO detail = new KnowledgeItemDetailVO();
        detail.setItemId(entity.getId());
        detail.setKbId(entity.getKbId());
        detail.setFileId(entity.getFileId());
        detail.setItemTitle(entity.getTitle());
        detail.setKnowledgeType(entity.getKnowledgeType());
        detail.setSourceType(entity.getSourceType() != null ? entity.getSourceType().getCode() : null);
        // 新数据读 ext_attrs.docKey；存量数据回落到 source_ref（历史 upload 为文件 hash）。
        String docKey = extractStringFromExtAttrs(entity.getExtAttrs(), "docKey");
        detail.setDocKey(docKey != null && !docKey.isBlank() ? docKey : entity.getSourceRef());
        detail.setDescription(entity.getSummary());
        detail.setFileName(fileAsset == null ? null : fileAsset.getFileName());
        detail.setContentType(fileAsset == null ? null : fileAsset.getMimeType());
        // fileAsset 优先；文本类 item 无 fileAsset，从 ext_attrs 取 objectKey
        detail.setObjectKey(
            fileAsset != null ? fileAsset.getObjectKey() : extractObjectKeyFromExtAttrs(entity.getExtAttrs()));
        detail.setItemStatus(entity.getStatus());
        detail.setParseStatus(entity.getParseStatus());
        detail.setVectorStatus(entity.getVectorStatus());
        detail.setIndexStatus(entity.getIndexStatus());
        // 审批发布态：缺省 published，向前兼容存量数据
        String reviewStatus = entity.getReviewStatus();
        detail.setReviewStatus(reviewStatus == null || reviewStatus.isBlank()
                ? "published" : reviewStatus);
        detail.setParentId(entity.getParentId());
        // 标签与元数据从 ext_attrs 映射，供 UI/API/MCP 读回闭环
        detail.setTags(extractTagsFromExtAttrs(entity.getExtAttrs()));
        detail.setMetadata(extractMetadataFromExtAttrs(entity.getExtAttrs()));
        // 文档密级从 ext_attrs 映射（缺省 normal，v2.2）
        detail.setClassificationLevel(extractStringFromExtAttrs(entity.getExtAttrs(), "classificationLevel"));
        return detail;
    }

    /** 从 ext_attrs.tags 读出标签列表（兼容 JSON 数组与逗号分隔字符串）。 */
    private static List<String> extractTagsFromExtAttrs(String extAttrsJson) {
        if (extAttrsJson == null || extAttrsJson.isBlank()) {
            return null;
        }
        try {
            JSONObject obj = JSONUtil.parseObj(extAttrsJson);
            Object tags = obj.get("tags");
            if (tags == null) {
                return null;
            }
            List<String> result = new ArrayList<>();
            if (tags instanceof JSONArray array) {
                for (Object o : array) {
                    if (o != null) {
                        result.add(String.valueOf(o));
                    }
                }
            } else {
                String raw = String.valueOf(tags);
                for (String part : raw.split(",")) {
                    String t = part.trim();
                    if (!t.isEmpty()) {
                        result.add(t);
                    }
                }
            }
            return result.isEmpty() ? null : result;
        } catch (Exception e) {
            return null;
        }
    }

    /** 从 ext_attrs.metadata 读出扩展元数据 Map。 */
    private static Map<String, Object> extractMetadataFromExtAttrs(String extAttrsJson) {
        if (extAttrsJson == null || extAttrsJson.isBlank()) {
            return null;
        }
        try {
            JSONObject obj = JSONUtil.parseObj(extAttrsJson);
            Object metadata = obj.get("metadata");
            if (metadata instanceof JSONObject metaObj) {
                return metaObj;
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String extractObjectKeyFromExtAttrs(String extAttrsJson) {
        return extractStringFromExtAttrs(extAttrsJson, "objectKey");
    }

    private static String extractStringFromExtAttrs(String extAttrsJson, String key) {
        if (extAttrsJson == null || extAttrsJson.isBlank()) {
            return null;
        }
        try {
            return JSONUtil.parseObj(extAttrsJson).getStr(key);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * ItemVersionEntity → ItemVersionVO。
     */
    public static ItemVersionVO toVersionVO(ItemVersionEntity entity) {
        ItemVersionVO vo = new ItemVersionVO();
        vo.setId(entity.getId());
        vo.setItemId(entity.getItemId());
        vo.setVersionSeq(entity.getVersionSeq());
        vo.setVersionNo(entity.getVersionNo());
        vo.setFileId(entity.getFileId());
        vo.setRawHash(entity.getRawHash());
        vo.setConfigFingerprint(entity.getConfigFingerprint());
        vo.setEmbeddingModel(entity.getEmbeddingModel());
        vo.setChangeDesc(entity.getChangeDesc());
        vo.setPublishedBy(entity.getPublishedBy());
        vo.setPublishedAt(entity.getPublishedAt());
        vo.setEffectiveAt(entity.getEffectiveAt());
        vo.setEffectiveState(entity.getEffectiveState());
        vo.setCreatedAt(entity.getCreatedAt());
        return vo;
    }
}
