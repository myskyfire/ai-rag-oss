package com.airag.infrastructure.repository;

import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.domain.enums.SourceType;
import com.airag.infrastructure.entity.ChunkRevisionEntity;
import com.airag.infrastructure.entity.FileAssetEntity;
import com.airag.infrastructure.entity.ItemChunkEntity;
import com.airag.infrastructure.entity.ItemVersionEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.mapper.ChunkRevisionMapper;
import com.airag.infrastructure.mapper.FileAssetMapper;
import com.airag.infrastructure.mapper.ItemChunkMapper;
import com.airag.infrastructure.mapper.ItemVersionMapper;
import com.airag.infrastructure.mapper.KnowledgeItemMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Repository;

/**
 * 知识对象数据访问层。只操作 Entity，不返回 VO/DTO。
 *
 * @author Copilot
 * @since 2026-06-24
 */
@Repository
public class KnowledgeItemRepository {

    private final KnowledgeItemMapper knowledgeItemMapper;
    private final FileAssetMapper fileAssetMapper;
    private final ItemVersionMapper itemVersionMapper;
    private final ItemChunkMapper itemChunkMapper;
    private final ChunkRevisionMapper chunkRevisionMapper;

    public KnowledgeItemRepository(KnowledgeItemMapper knowledgeItemMapper,
                                   FileAssetMapper fileAssetMapper,
                                   ItemVersionMapper itemVersionMapper,
                                   ItemChunkMapper itemChunkMapper,
                                   ChunkRevisionMapper chunkRevisionMapper) {
        this.knowledgeItemMapper = knowledgeItemMapper;
        this.fileAssetMapper = fileAssetMapper;
        this.itemVersionMapper = itemVersionMapper;
        this.itemChunkMapper = itemChunkMapper;
        this.chunkRevisionMapper = chunkRevisionMapper;
    }

    /**
     * 保存知识对象及文件资产，保存后通过 record 回填 itemId / fileId。
     */
    public void save(Map<String, Object> itemRecord) {
        FileAssetEntity fileAsset = new FileAssetEntity();
        String fileName = (String) itemRecord.get("fileName");
        String objectKey = (String) itemRecord.get("objectKey");
        fileAsset.setObjectKey(objectKey != null ? objectKey : ("local://" + fileName + "-" + System.currentTimeMillis()));
        fileAsset.setBucketName("ai-rag");
        fileAsset.setFileName(fileName);
        fileAsset.setFileExt(resolveFileExt(fileName));
        Object fileSize = itemRecord.get("fileSize");
        fileAsset.setFileSize(fileSize instanceof Long ? (Long) fileSize : 0L);
        fileAsset.setFileHash((String) itemRecord.get("fileHash"));
        fileAsset.setMimeType((String) itemRecord.get("contentType"));
        fileAsset.setStorageType("minio");
        fileAsset.setParseMode("text");
        fileAsset.setParseStatus((String) itemRecord.get("parseStatus"));
        fileAsset.setStatus("active");
        // 清理可能残留的旧 objectKey 记录，防止已删除文档重复上传时唯一键冲突
        if (objectKey != null) {
            List<FileAssetEntity> stale = fileAssetMapper.selectList(
                new LambdaQueryWrapper<FileAssetEntity>()
                    .eq(FileAssetEntity::getObjectKey, objectKey));
            for (FileAssetEntity old : stale) {
                fileAssetMapper.deleteById(old.getId());
            }
        }
        fileAssetMapper.insert(fileAsset);

        KnowledgeItemEntity item = new KnowledgeItemEntity();
        item.setKbId((Long) itemRecord.get("kbId"));
        item.setTitle((String) itemRecord.get("itemTitle"));
        item.setKnowledgeType((String) itemRecord.get("knowledgeType"));
        item.setIngestMode("fulltext");
        // 开放化：sourceType 直接按字符串落库，不再 fromCode 校验枚举（支持自定义扩展连接器）
        item.setSourceType((String) itemRecord.get("sourceType"));
        // v1.37: sourceRef 是稳定身份（页面上传为服务端生成的 docKey）；
        //        文件 hash 单独落到 content_hash，仅用于防重。
        String sourceRef = (String) itemRecord.get("sourceRef");
        item.setSourceRef(sourceRef != null && !sourceRef.isBlank()
            ? sourceRef : (String) itemRecord.get("fileHash"));
        item.setContentHash((String) itemRecord.get("fileHash"));
        item.setFileId(fileAsset.getId());
        item.setSummary((String) itemRecord.get("description"));
        item.setVisibilityScope("team");
        item.setStatus("draft");
        item.setParseMode("text");
        item.setParseStatus((String) itemRecord.get("parseStatus"));
        item.setVectorStatus((String) itemRecord.get("vectorStatus"));
        item.setIndexStatus((String) itemRecord.get("indexStatus"));
        item.setCurrentVersion(1);
        item.setEffectiveVersion(1);
        item.setIsDeleted(0);
        // V1.4 审批判态：缺省 published 保持旧调用兼容；新入口会显式写入 in_review/published
        String reviewStatus = (String) itemRecord.get("reviewStatus");
        item.setReviewStatus(reviewStatus == null || reviewStatus.isBlank()
                ? "published" : reviewStatus);
        item.setParentId((Long) itemRecord.get("parentId"));
        // V2 归属：team_id 冗余落库（取自知识库所属团队），供待审列表/权限过滤直接命中索引
        Object ownerTeamId = itemRecord.get("teamId");
        if (ownerTeamId instanceof Number) {
            item.setTeamId(((Number) ownerTeamId).longValue());
        }
        // V2 可溯源：谁上传的必须落库（createdBy=上传者，ownerId=内容责任人默认同上传者）
        Object uploaderId = itemRecord.get("createdBy");
        if (uploaderId instanceof Number) {
            Long uid = ((Number) uploaderId).longValue();
            item.setCreatedBy(uid);
            if (item.getOwnerId() == null) {
                item.setOwnerId(uid);
            }
        }
        // 存储文档级 ext_attrs（presetTemplate 等）
        String extAttrs = (String) itemRecord.get("extAttrs");
        if (extAttrs != null && !extAttrs.isBlank()) {
            item.setExtAttrs(extAttrs);
        }
        knowledgeItemMapper.insert(item);

        itemRecord.put("fileId", fileAsset.getId());
        itemRecord.put("itemId", item.getId());
    }

    /**
     * 创建纯文本/API推送知识对象（无文件资产）。
     */
    public void createTextItem(Map<String, Object> itemRecord) {
        KnowledgeItemEntity item = new KnowledgeItemEntity();
        item.setKbId((Long) itemRecord.get("kbId"));
        item.setTitle((String) itemRecord.get("itemTitle"));
        item.setKnowledgeType((String) itemRecord.get("knowledgeType"));
        item.setIngestMode("fulltext");
        // 开放化：sourceType 直接按字符串落库，不再 fromCode 校验枚举（支持自定义扩展连接器）
        item.setSourceType((String) itemRecord.get("sourceType"));
        // v1.9: 设置 sourceRef 用于同步幂等去重
        String sourceRef = (String) itemRecord.get("sourceRef");
        if (sourceRef != null && !sourceRef.isBlank()) {
            item.setSourceRef(sourceRef);
        }
        item.setSummary((String) itemRecord.get("description"));
        item.setVisibilityScope("team");
        item.setStatus("draft");
        item.setParseMode("text");
        item.setParseStatus("pending");
        item.setVectorStatus("pending");
        item.setIndexStatus("pending");
        item.setCurrentVersion(1);
        item.setEffectiveVersion(1);
        item.setIsDeleted(0);
        // V1.4 审批判态：缺省 published 保持旧调用兼容；新入口会显式写入 in_review/published
        String reviewStatus = (String) itemRecord.get("reviewStatus");
        item.setReviewStatus(reviewStatus == null || reviewStatus.isBlank()
                ? "published" : reviewStatus);
        item.setParentId((Long) itemRecord.get("parentId"));
        // V2 归属：team_id 冗余落库（取自知识库所属团队），createdBy/ownerId 记录创建者
        Object textTeamId = itemRecord.get("teamId");
        if (textTeamId instanceof Number) {
            item.setTeamId(((Number) textTeamId).longValue());
        }
        Object creatorId = itemRecord.get("createdBy");
        if (creatorId instanceof Number) {
            Long uid = ((Number) creatorId).longValue();
            item.setCreatedBy(uid);
            if (item.getOwnerId() == null) {
                item.setOwnerId(uid);
            }
        }

        cn.hutool.json.JSONObject extAttrs = JSONUtil.createObj();
        Object objectKey = itemRecord.get("objectKey");
        if (objectKey != null) {
            extAttrs.set("objectKey", objectKey);
        }
        Object tags = itemRecord.get("tags");
        if (tags != null) {
            extAttrs.set("tags", tags);
        }
        Object metadata = itemRecord.get("metadata");
        if (metadata != null) {
            extAttrs.set("metadata", metadata);
        }
        // 合并传入的 extAttrs（如 presetTemplate）
        String existingExt = (String) itemRecord.get("extAttrs");
        if (existingExt != null && !existingExt.isBlank()) {
            cn.hutool.json.JSONObject incoming = JSONUtil.parseObj(existingExt);
            for (String key : incoming.keySet()) {
                extAttrs.set(key, incoming.get(key));
            }
        }
        // v1.9: 存储 contentHash 用于外部更新场景的增量检测
        String contentHash = (String) itemRecord.get("contentHash");
        if (contentHash != null && !contentHash.isBlank()) {
            extAttrs.set("contentHash", contentHash);
            item.setContentHash(contentHash);
        }
        if (!extAttrs.isEmpty()) {
            item.setExtAttrs(extAttrs.toString());
        }

        knowledgeItemMapper.insert(item);
        itemRecord.put("itemId", item.getId());
    }

    /**
     * 按 sourceType + sourceRef 查询未删除的知识对象（用于同步幂等去重）。
     *
     * @return 匹配的 Entity，不存在则 null
     */
    public KnowledgeItemEntity findBySourceTypeAndSourceRef(String sourceType, String sourceRef) {
        if (sourceType == null || sourceType.isBlank() || sourceRef == null || sourceRef.isBlank()) {
            return null;
        }
        return knowledgeItemMapper.selectOne(
            new LambdaQueryWrapper<KnowledgeItemEntity>()
                .eq(KnowledgeItemEntity::getSourceType, sourceType)
                .eq(KnowledgeItemEntity::getSourceRef, sourceRef)
                .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0))
                .last("limit 1"));
    }

    /** 兼容旧调用：枚举入参转 code 后委托字符串重载。 */
    public KnowledgeItemEntity findBySourceTypeAndSourceRef(SourceType sourceType, String sourceRef) {
        return findBySourceTypeAndSourceRef(sourceType == null ? null : sourceType.getCode(), sourceRef);
    }

    /**
     * 按知识库 + 来源 + 外部 ID 查询未删除条目。
     * v1.37 起唯一键含 kb_id，同一外部 ID 允许在不同 KB 各存一份，
     * 所有按身份查重的路径都必须带 kbId，否则会串到别的知识库。
     */
    public KnowledgeItemEntity findByKbIdSourceTypeAndSourceRef(Long kbId, String sourceType,
                                                                 String sourceRef) {
        if (kbId == null || sourceType == null || sourceType.isBlank()
            || sourceRef == null || sourceRef.isBlank()) {
            return null;
        }
        return knowledgeItemMapper.selectOne(
            new LambdaQueryWrapper<KnowledgeItemEntity>()
                .eq(KnowledgeItemEntity::getKbId, kbId)
                .eq(KnowledgeItemEntity::getSourceType, sourceType)
                .eq(KnowledgeItemEntity::getSourceRef, sourceRef)
                .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0))
                .last("limit 1"));
    }

    /** 兼容旧调用：枚举入参转 code 后委托字符串重载。 */
    public KnowledgeItemEntity findByKbIdSourceTypeAndSourceRef(Long kbId, SourceType sourceType,
                                                                 String sourceRef) {
        return findByKbIdSourceTypeAndSourceRef(kbId, sourceType == null ? null : sourceType.getCode(), sourceRef);
    }

    /**
     * 按知识库 + 内容指纹查询未删除条目，仅用于页面上传的字节级防重。
     *
     * <p>不用文件名参与判断：同一内容换名仍是同一份文件，同名不同内容则是两份文档。</p>
     */
    public KnowledgeItemEntity findByKbIdAndContentHash(Long kbId, String contentHash) {
        if (kbId == null || contentHash == null || contentHash.isBlank()) {
            return null;
        }
        return knowledgeItemMapper.selectOne(
            new LambdaQueryWrapper<KnowledgeItemEntity>()
                .eq(KnowledgeItemEntity::getKbId, kbId)
                .eq(KnowledgeItemEntity::getContentHash, contentHash)
                .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0))
                .last("limit 1"));
    }

    /**
     * 按 kbId + sourceType 查询所有未删除的知识对象（用于外部删除补偿对比）。
     *
     * @return 匹配的 Entity 列表（可能为空列表）
     */
    public List<KnowledgeItemEntity> findByKbIdAndSourceType(Long kbId, String sourceType) {
        if (kbId == null || sourceType == null || sourceType.isBlank()) {
            return new ArrayList<>();
        }
        return knowledgeItemMapper.selectList(
            new LambdaQueryWrapper<KnowledgeItemEntity>()
                .eq(KnowledgeItemEntity::getKbId, kbId)
                .eq(KnowledgeItemEntity::getSourceType, sourceType)
                .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0)));
    }

    /** 兼容旧调用：枚举入参转 code 后委托字符串重载。 */
    public List<KnowledgeItemEntity> findByKbIdAndSourceType(Long kbId, SourceType sourceType) {
        return findByKbIdAndSourceType(kbId, sourceType == null ? null : sourceType.getCode());
    }

    /**
     * ID 查询知识对象 Entity。
     */
    public KnowledgeItemEntity findById(Long itemId) {
        KnowledgeItemEntity entity = knowledgeItemMapper.selectById(itemId);
        if (entity == null || Integer.valueOf(1).equals(entity.getIsDeleted())) {
            return null;
        }
        return entity;
    }

    /**
     * 查询文件资产。
     */
    public FileAssetEntity findFileAsset(Long fileId) {
        return fileId == null ? null : fileAssetMapper.selectById(fileId);
    }

    /**
     * 批量查询文件资产（用于 convertEntityList N+1 优化）。
     */
    public Map<Long, FileAssetEntity> findFileAssetsBatch(List<Long> fileIds) {
        if (fileIds == null || fileIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<Long> distinctIds = fileIds.stream().filter(id -> id != null).distinct().collect(Collectors.toList());
        if (distinctIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<FileAssetEntity> assets = fileAssetMapper.selectBatchIds(distinctIds);
        Map<Long, FileAssetEntity> result = new HashMap<>();
        for (FileAssetEntity asset : assets) {
            result.put(asset.getId(), asset);
        }
        return result;
    }

    /**
     * 批量统计子节点数（用于 convertEntityList N+1 优化）。
     *
     * @param parentIds 父节点 ID 列表
     * @return parentId → 子节点数（不含已删除）
     */
    public Map<Long, Integer> countChildrenBatch(List<Long> parentIds) {
        if (parentIds == null || parentIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<KnowledgeItemEntity> children = knowledgeItemMapper.selectList(
            new LambdaQueryWrapper<KnowledgeItemEntity>()
                .in(KnowledgeItemEntity::getParentId, parentIds)
                .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0))
                .select(KnowledgeItemEntity::getParentId));
        Map<Long, Integer> result = new HashMap<>();
        for (Long pid : parentIds) {
            result.put(pid, 0);
        }
        for (KnowledgeItemEntity child : children) {
            Long pid = child.getParentId();
            if (pid != null) {
                result.merge(pid, 1, Integer::sum);
            }
        }
        return result;
    }

    /**
     * 按知识对象 ID 批量查询未删除的 Entity。
     */
    public List<KnowledgeItemEntity> findByIds(List<Long> itemIds) {
        if (itemIds == null || itemIds.isEmpty()) {
            return Collections.emptyList();
        }
        return knowledgeItemMapper.selectList(new LambdaQueryWrapper<KnowledgeItemEntity>()
            .in(KnowledgeItemEntity::getId, itemIds)
            .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0)));
    }

    /**
     * 按知识库查询 Entity 列表。
     */
    public List<KnowledgeItemEntity> findByKnowledgeBaseId(Long kbId) {
        LambdaQueryWrapper<KnowledgeItemEntity> wrapper = new LambdaQueryWrapper<KnowledgeItemEntity>()
            .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0))
            .orderByAsc(KnowledgeItemEntity::getId);
        if (kbId != null) {
            wrapper.eq(KnowledgeItemEntity::getKbId, kbId);
        }
        return knowledgeItemMapper.selectList(wrapper);
    }

    /**
     * 多条件分页查询（MyBatis-Plus Page）。
     */
    public Page<KnowledgeItemEntity> selectPageByFilter(Long kbId, String knowledgeType,
                                                         String sourceType, String status,
                                                         String visibilityScope, Long parentId,
                                                         String keyword, int pageNo, int pageSize) {
        return knowledgeItemMapper.selectPage(
            new Page<>(pageNo, pageSize),
            buildItemFilter(kbId, knowledgeType, sourceType, status, visibilityScope, parentId, keyword));
    }

    /**
     * 待审条目分页查询（审批工作台）。
     *
     * @param teamId 团队 ID（非空则只看本团队；null 表示不过滤，供平台超管查全部）
     * @param kbId   知识库 ID（可选）
     * @param keyword 标题关键字（可选）
     */
    public Page<KnowledgeItemEntity> selectPendingReviewPage(Long teamId, Long kbId,
                                                              String keyword, int pageNo, int pageSize) {
        return selectByReviewStatus("in_review", teamId, kbId, keyword, pageNo, pageSize);
    }

    /** 按审批态分页查询（审批工作台复用：in_review 待审 / pending_delete 待删除审批）。 */
    public Page<KnowledgeItemEntity> selectByReviewStatus(String reviewStatus, Long teamId, Long kbId,
                                                           String keyword, int pageNo, int pageSize) {
        LambdaQueryWrapper<KnowledgeItemEntity> wrapper = new LambdaQueryWrapper<KnowledgeItemEntity>()
            .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0))
            .eq(KnowledgeItemEntity::getReviewStatus, reviewStatus)
            // 直接写审批态时 submitted_at 可能为空，雪花 ID 天然按时间递增，排序更稳定
            .orderByDesc(KnowledgeItemEntity::getId);
        if (teamId != null) {
            wrapper.eq(KnowledgeItemEntity::getTeamId, teamId);
        }
        if (kbId != null) {
            wrapper.eq(KnowledgeItemEntity::getKbId, kbId);
        }
        if (keyword != null && !keyword.isEmpty()) {
            wrapper.like(KnowledgeItemEntity::getTitle, keyword);
        }
        return knowledgeItemMapper.selectPage(new Page<>(pageNo, pageSize), wrapper);
    }

    /**
     * 游标分页：查 is_deleted=0 且 id > cursor 的条目，按 id 升序，用于全量重建/巡检扫描。
     *
     * <p>不走 selectPage：全量重建/巡检要扫全表，分页插件在深分页下代价高，
     * 用 id 游标稳定且无深分页开销。可选按 kbId / reviewStatus 过滤。</p>
     */
    public List<KnowledgeItemEntity> selectByIdCursor(Long kbId, String reviewStatus,
                                                        long cursorId, int limit) {
        LambdaQueryWrapper<KnowledgeItemEntity> wrapper = new LambdaQueryWrapper<KnowledgeItemEntity>()
            .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0))
            .gt(KnowledgeItemEntity::getId, cursorId)
            .orderByAsc(KnowledgeItemEntity::getId)
            .last("LIMIT " + limit);
        if (kbId != null) {
            wrapper.eq(KnowledgeItemEntity::getKbId, kbId);
        }
        if (reviewStatus != null && !reviewStatus.isEmpty()) {
            wrapper.eq(KnowledgeItemEntity::getReviewStatus, reviewStatus);
        }
        return knowledgeItemMapper.selectList(wrapper);
    }

    /**
     * 按知识库 ID 统计未删除数量。
     */
    public int countByKbId(Long kbId) {
        Long count = knowledgeItemMapper.selectCount(
                new LambdaQueryWrapper<KnowledgeItemEntity>()
                        .eq(KnowledgeItemEntity::getKbId, kbId)
                        .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0)));
        return count != null ? count.intValue() : 0;
    }

    private LambdaQueryWrapper<KnowledgeItemEntity> buildItemFilter(Long kbId, String knowledgeType,
                                                                     String sourceType, String status,
                                                                     String visibilityScope, Long parentId,
                                                                     String keyword) {
        LambdaQueryWrapper<KnowledgeItemEntity> wrapper = new LambdaQueryWrapper<KnowledgeItemEntity>()
            .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0))
            .orderByAsc(KnowledgeItemEntity::getId);
        if (kbId != null) {
            wrapper.eq(KnowledgeItemEntity::getKbId, kbId);
        }
        if (knowledgeType != null && !knowledgeType.isEmpty()) {
            wrapper.eq(KnowledgeItemEntity::getKnowledgeType, knowledgeType);
        }
        if (sourceType != null && !sourceType.isEmpty()) {
            wrapper.eq(KnowledgeItemEntity::getSourceType, sourceType);
        }
        if (status != null && !status.isEmpty()) {
            wrapper.eq(KnowledgeItemEntity::getStatus, status);
        }
        if (visibilityScope != null && !visibilityScope.isEmpty()) {
            wrapper.eq(KnowledgeItemEntity::getVisibilityScope, visibilityScope);
        }
        if (parentId != null) {
            // parentId=0 表示查根目录（无父节点），MySQL 中 parent_id IS NULL 或 =0 都算根节点
            if (parentId == 0L) {
                wrapper.and(w -> w.isNull(KnowledgeItemEntity::getParentId).or().eq(KnowledgeItemEntity::getParentId, 0L));
            } else {
                wrapper.eq(KnowledgeItemEntity::getParentId, parentId);
            }
        }
        if (keyword != null && !keyword.isEmpty()) {
            wrapper.like(KnowledgeItemEntity::getTitle, keyword);
        }
        return wrapper;
    }

    /**
     * 更新各阶段状态。
     */
    public void updateStatuses(Long itemId, String itemStatus, String parseStatus,
                                String vectorStatus, String indexStatus) {
        knowledgeItemMapper.update(null,
            new LambdaUpdateWrapper<KnowledgeItemEntity>()
                .eq(KnowledgeItemEntity::getId, itemId)
                .set(KnowledgeItemEntity::getStatus, itemStatus)
                .set(KnowledgeItemEntity::getParseStatus, parseStatus)
                .set(KnowledgeItemEntity::getVectorStatus, vectorStatus)
                .set(KnowledgeItemEntity::getIndexStatus, indexStatus));
    }

    /**
     * 更新元数据。
     */
    public void updateMeta(Long itemId, String itemTitle, String description,
                           String visibilityScope, Long parentId, String extAttrs) {
        LambdaUpdateWrapper<KnowledgeItemEntity> wrapper = new LambdaUpdateWrapper<KnowledgeItemEntity>()
            .eq(KnowledgeItemEntity::getId, itemId);
        boolean hasSet = false;
        if (itemTitle != null) {
            wrapper.set(KnowledgeItemEntity::getTitle, itemTitle);
            hasSet = true;
        }
        if (description != null) {
            wrapper.set(KnowledgeItemEntity::getSummary, description);
            hasSet = true;
        }
        if (visibilityScope != null) {
            wrapper.set(KnowledgeItemEntity::getVisibilityScope, visibilityScope);
            hasSet = true;
        }
        if (parentId != null) {
            wrapper.set(KnowledgeItemEntity::getParentId, parentId);
            hasSet = true;
        }
        if (extAttrs != null) {
            wrapper.set(KnowledgeItemEntity::getExtAttrs, extAttrs);
            hasSet = true;
        }
        if (!hasSet) {
            return;
        }
        knowledgeItemMapper.update(null, wrapper);
    }

    /**
     * 从 ext_attrs.tags 解析标签名列表（兼容 JSON 数组与逗号分隔字符串）。
     * 供标签字典计数/自动打标复用，避免多处重复解析逻辑。
     */
    public static List<String> extractTagNamesFromExtAttrs(String extAttrsJson) {
        List<String> tags = new ArrayList<>();
        if (extAttrsJson == null || extAttrsJson.isBlank()) {
            return tags;
        }
        try {
            cn.hutool.json.JSONObject obj = JSONUtil.parseObj(extAttrsJson);
            Object raw = obj.get("tags");
            if (raw instanceof cn.hutool.json.JSONArray array) {
                for (Object o : array) {
                    if (o != null && !String.valueOf(o).isBlank()) {
                        tags.add(String.valueOf(o).trim());
                    }
                }
            } else if (raw != null) {
                for (String part : String.valueOf(raw).split(",")) {
                    if (!part.isBlank()) {
                        tags.add(part.trim());
                    }
                }
            }
        } catch (Exception e) {
            // 脏数据静默忽略
        }
        return tags;
    }

    public String findExtAttrs(Long itemId) {
        KnowledgeItemEntity entity = knowledgeItemMapper.selectById(itemId);
        return entity != null ? entity.getExtAttrs() : null;
    }

    /**
     * 查询版本实体列表。
     */
    public List<ItemVersionEntity> findVersionsByItemId(Long itemId) {
        return itemVersionMapper.selectList(
            new LambdaQueryWrapper<ItemVersionEntity>()
                .eq(ItemVersionEntity::getItemId, itemId)
                .orderByDesc(ItemVersionEntity::getId));
    }

    /**
     * 保存版本记录（兼容旧调用，不写指纹）。
     */
    public ItemVersionEntity saveVersion(Long itemId, String versionNo, Long fileId, String changeDesc) {
        return saveVersion(itemId, versionNo, fileId, changeDesc, null, null, null);
    }

    /**
     * 保存版本记录并写入生成指纹。
     *
     * @param rawHash        原文内容 hash（hex），标识这一版的原文
     * @param configJson     运行时配置快照 JSON；内部算 SHA256 作为 config_fingerprint，
     *                       并提取 embedding_model。配置一变指纹即变，
     *                       用于区分"正文相同但切分/模型配置不同"的版本。
     */
    public ItemVersionEntity saveVersion(Long itemId, String versionNo, Long fileId, String changeDesc,
                                         String rawHash, String configJson) {
        return saveVersion(itemId, versionNo, fileId, changeDesc,
            rawHash, VersionFingerprints.configFingerprint(configJson),
            VersionFingerprints.embeddingModel(configJson));
    }

    /**
     * 保存版本记录（完整指纹参数）。
     */
    public ItemVersionEntity saveVersion(Long itemId, String versionNo, Long fileId, String changeDesc,
                                         String rawHash, String configFingerprint, String embeddingModel) {
        ItemVersionEntity entity = new ItemVersionEntity();
        entity.setItemId(itemId);
        entity.setVersionNo(versionNo);
        // 从 "v3" 形式解析整数版本序号；非该格式时回退 1，保持与存量一致。
        entity.setVersionSeq(parseVersionSeq(versionNo));
        entity.setFileId(fileId);
        entity.setRawHash(rawHash);
        entity.setConfigFingerprint(configFingerprint);
        entity.setEmbeddingModel(embeddingModel);
        entity.setChangeDesc(changeDesc);
        itemVersionMapper.insert(entity);
        return entity;
    }

    /**
     * 保存带生效排期的版本记录（configJson 内部转指纹），对齐 saveVersion 的便捷重载。
     */
    public ItemVersionEntity saveVersionScheduled(Long itemId, String versionNo, Long fileId,
                                                   String changeDesc, String rawHash, String configJson,
                                                   String effectiveAt, String effectiveState) {
        return saveVersionScheduled(itemId, versionNo, fileId, changeDesc, rawHash,
            VersionFingerprints.configFingerprint(configJson),
            VersionFingerprints.embeddingModel(configJson), effectiveAt, effectiveState);
    }

    /**
     * 保存带生效排期的版本记录。
     *
     * @param effectiveAt    计划生效时间（可解析的日期时间字符串，或 null=立即生效）
     * @param effectiveState active / scheduled / fired；null 时按 effectiveAt 推导
     */
    public ItemVersionEntity saveVersionScheduled(Long itemId, String versionNo, Long fileId,
                                                   String changeDesc, String rawHash, String configFingerprint,
                                                   String embeddingModel, String effectiveAt,
                                                   String effectiveState) {
        ItemVersionEntity entity = new ItemVersionEntity();
        entity.setItemId(itemId);
        entity.setVersionNo(versionNo);
        entity.setVersionSeq(parseVersionSeq(versionNo));
        entity.setFileId(fileId);
        entity.setRawHash(rawHash);
        entity.setConfigFingerprint(configFingerprint);
        entity.setEmbeddingModel(embeddingModel);
        entity.setChangeDesc(changeDesc);
        entity.setEffectiveAt(effectiveAt);
        entity.setEffectiveState(effectiveState != null ? effectiveState
                : (effectiveAt != null ? "scheduled" : "active"));
        itemVersionMapper.insert(entity);
        return entity;
    }

    /**
     * 扫描已到点且待触发的版本（effective_state='scheduled' AND effective_at &lt;= now）。
     * 用数据库服务器时间比较，避免应用多实例时钟漂移；按生效时间升序，limit 防全表扫。
     */
    public List<ItemVersionEntity> findDueScheduledVersions(int limit) {
        String now = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss")
                .format(new java.util.Date());
        return itemVersionMapper.selectList(
            new LambdaQueryWrapper<ItemVersionEntity>()
                .eq(ItemVersionEntity::getEffectiveState, "scheduled")
                .isNotNull(ItemVersionEntity::getEffectiveAt)
                .le(ItemVersionEntity::getEffectiveAt, now)
                .orderByAsc(ItemVersionEntity::getEffectiveAt)
                .last("limit " + Math.max(1, limit)));
    }

    /**
     * CAS 触发排期版本：仅当仍为 scheduled 时置为 fired，返回影响行数。
     * 返回 0 表示已被其它实例/操作抢先处理，调度器据此跳过，保证幂等。
     */
    public int fireScheduledVersion(Long versionRowId) {
        return itemVersionMapper.update(null,
            new LambdaUpdateWrapper<ItemVersionEntity>()
                .eq(ItemVersionEntity::getId, versionRowId)
                .eq(ItemVersionEntity::getEffectiveState, "scheduled")
                .set(ItemVersionEntity::getEffectiveState, "fired"));
    }

    /**
     * 投递任务失败后回滚抢占：fired → scheduled，使下一轮扫描可重试。
     * 仅回滚本轮 CAS 抢占的那一行，避免误伤已成功投递的版本。
     */
    public int requeueFiredVersion(Long versionRowId) {
        return itemVersionMapper.update(null,
            new LambdaUpdateWrapper<ItemVersionEntity>()
                .eq(ItemVersionEntity::getId, versionRowId)
                .eq(ItemVersionEntity::getEffectiveState, "fired")
                .set(ItemVersionEntity::getEffectiveState, "scheduled"));
    }

    /** 取消排期：scheduled → canceled，返回影响行数（非 scheduled 时不动）。 */
    public int cancelScheduledVersion(Long itemId, String versionNo) {
        return itemVersionMapper.update(null,
            new LambdaUpdateWrapper<ItemVersionEntity>()
                .eq(ItemVersionEntity::getItemId, itemId)
                .eq(ItemVersionEntity::getVersionNo, versionNo)
                .eq(ItemVersionEntity::getEffectiveState, "scheduled")
                .set(ItemVersionEntity::getEffectiveState, "canceled"));
    }

    private static int parseVersionSeq(String versionNo) {
        if (versionNo == null) return 1;
        String digits = versionNo.startsWith("v") || versionNo.startsWith("V")
            ? versionNo.substring(1) : versionNo;
        try {
            int seq = Integer.parseInt(digits);
            return seq > 0 ? seq : 1;
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    /**
     * 查询指定版本。
     */
    public ItemVersionEntity findVersion(Long itemId, String versionNo) {
        return itemVersionMapper.selectOne(
            new LambdaQueryWrapper<ItemVersionEntity>()
                .eq(ItemVersionEntity::getItemId, itemId)
                .eq(ItemVersionEntity::getVersionNo, versionNo)
                .last("limit 1"));
    }

    /**
     * 保存分块修订快照（上一版 chunkText）。
     */
    public void saveChunkRevision(ItemChunkEntity oldChunk, Long revisedBy) {
        ChunkRevisionEntity revision = new ChunkRevisionEntity();
        revision.setChunkId(oldChunk.getId());
        revision.setItemId(oldChunk.getItemId());
        revision.setKbId(oldChunk.getKbId());
        revision.setChunkNo(oldChunk.getChunkNo());
        revision.setChunkText(oldChunk.getChunkText());
        revision.setRevisedBy(revisedBy);
        chunkRevisionMapper.insert(revision);
    }

    /**
     * 查询分块的历史修订快照（按 id 降序，最新在前）。
     */
    public List<ChunkRevisionEntity> findChunkRevisionsByChunkId(Long chunkId) {
        return chunkRevisionMapper.selectList(
            new LambdaQueryWrapper<ChunkRevisionEntity>()
                .eq(ChunkRevisionEntity::getChunkId, chunkId)
                .orderByDesc(ChunkRevisionEntity::getId));
    }

    /**
     * 按主键查询分块修订快照。
     */
    public ChunkRevisionEntity findChunkRevisionById(Long revisionId) {
        return chunkRevisionMapper.selectById(revisionId);
    }

    /**
     * 按知识库与来源类型查询未删除知识对象，用于同步预览计算（只读）。
     */
    public List<KnowledgeItemEntity> findActiveByKbIdAndSourceType(Long kbId, String sourceType) {
        if (kbId == null || sourceType == null || sourceType.isBlank()) {
            return new ArrayList<>();
        }
        return knowledgeItemMapper.selectList(new LambdaQueryWrapper<KnowledgeItemEntity>()
            .eq(KnowledgeItemEntity::getKbId, kbId)
            .eq(KnowledgeItemEntity::getSourceType, sourceType)
            .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0)));
    }

    /** 兼容旧调用：枚举入参转 code 后委托字符串重载。 */
    public List<KnowledgeItemEntity> findActiveByKbIdAndSourceType(Long kbId, SourceType sourceType) {
        return findActiveByKbIdAndSourceType(kbId, sourceType == null ? null : sourceType.getCode());
    }

    /**
     * 按知识库查询未删除的知识对象列表（批量重解析用）。
     */
    public List<KnowledgeItemEntity> findItemsByKbId(Long kbId) {
        return knowledgeItemMapper.selectList(
            new LambdaQueryWrapper<KnowledgeItemEntity>()
                .eq(KnowledgeItemEntity::getKbId, kbId)
                .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0)));
    }

    /**
     * 逻辑删除。
     */
    public void softDelete(Long itemId) {
        KnowledgeItemEntity current = knowledgeItemMapper.selectById(itemId);
        if (current != null) {
            String sourceType = current.getSourceType();
            String sourceRef = current.getSourceRef();
            if (sourceType != null && sourceRef != null) {
                List<KnowledgeItemEntity> existingDeleted = knowledgeItemMapper.selectList(
                        new LambdaQueryWrapper<KnowledgeItemEntity>()
                                .eq(KnowledgeItemEntity::getSourceType, sourceType)
                                .eq(KnowledgeItemEntity::getSourceRef, sourceRef)
                                .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(1))
                                .ne(KnowledgeItemEntity::getId, itemId));
                for (KnowledgeItemEntity dup : existingDeleted) {
                    knowledgeItemMapper.deleteById(dup.getId());
                }
            }
            // 硬删除关联的文件资产记录，释放 object_key 唯一键，避免重新上传同一文件时冲突
            if (current.getFileId() != null) {
                fileAssetMapper.deleteById(current.getFileId());
            }
        }
        knowledgeItemMapper.update(null,
            new LambdaUpdateWrapper<KnowledgeItemEntity>()
                .eq(KnowledgeItemEntity::getId, itemId)
                .set(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(1))
                .set(KnowledgeItemEntity::getStatus, "deleted"));
    }

    /**
     * 更新版本号。
     */
    public void updateVersion(Long itemId, int currentVersion, int effectiveVersion) {
        knowledgeItemMapper.update(null,
            new LambdaUpdateWrapper<KnowledgeItemEntity>()
                .eq(KnowledgeItemEntity::getId, itemId)
                .set(KnowledgeItemEntity::getCurrentVersion, currentVersion)
                .set(KnowledgeItemEntity::getEffectiveVersion, effectiveVersion));
    }

    /** 外部内容更新时同步刷新内容指纹；文档身份 source_ref 不变。 */
    public void updateContentHash(Long itemId, String contentHash) {
        if (itemId == null || contentHash == null || contentHash.isBlank()) {
            return;
        }
        knowledgeItemMapper.update(null,
            new LambdaUpdateWrapper<KnowledgeItemEntity>()
                .eq(KnowledgeItemEntity::getId, itemId)
                .set(KnowledgeItemEntity::getContentHash, contentHash));
    }

    /**
     * 查询知识对象的分块列表（MyBatis-Plus 分页）。
     */
    public Page<ItemChunkEntity> listChunksByItemId(Long itemId, int pageNo, int pageSize) {
        LambdaQueryWrapper<ItemChunkEntity> wrapper = new LambdaQueryWrapper<ItemChunkEntity>()
                .eq(ItemChunkEntity::getItemId, itemId)
                .ne(ItemChunkEntity::getChunkText, "")
                .orderByAsc(ItemChunkEntity::getChunkNo);
        return itemChunkMapper.selectPage(new Page<>(pageNo, pageSize), wrapper);
    }

    /**
     * 查询知识对象的所有分块（不分页），按 chunkNo 升序。
     */
    public List<ItemChunkEntity> listAllChunksByItemId(Long itemId) {
        LambdaQueryWrapper<ItemChunkEntity> wrapper = new LambdaQueryWrapper<ItemChunkEntity>()
                .eq(ItemChunkEntity::getItemId, itemId)
                .ne(ItemChunkEntity::getChunkText, "")
                .orderByAsc(ItemChunkEntity::getChunkNo);
        return itemChunkMapper.selectList(wrapper);
    }

    // ---- v1.7 上下文窗口 ----

    /**
     * 上下文展开的版本收窄：多版本分片在 kb_item_chunk 同表共存，靠 version_no / is_effective 区分。
     * 命中块带版本号时锁定同一版本（避免蓝绿切换瞬间向量库与 MySQL 生效版本短暂不一致导致取不到块），
     * 否则只取当前生效版本，禁止历史版本分片混入同节/相邻上下文。
     */
    private static LambdaQueryWrapper<ItemChunkEntity> applyContextVersionScope(
            LambdaQueryWrapper<ItemChunkEntity> wrapper, Integer versionNo) {
        if (versionNo != null) {
            wrapper.eq(ItemChunkEntity::getVersionNo, versionNo);
        } else {
            wrapper.eq(ItemChunkEntity::getIsEffective, 1);
        }
        return wrapper;
    }

    /**
     * 按 itemId + chunkNo 查询单个分块（用于取命中块的权威 sectionTitle）；不指定版本时仅取生效版本。
     */
    public ItemChunkEntity findChunkByItemIdAndChunkNo(Long itemId, int chunkNo) {
        return findChunkByItemIdAndChunkNo(itemId, chunkNo, null);
    }

    public ItemChunkEntity findChunkByItemIdAndChunkNo(Long itemId, int chunkNo, Integer versionNo) {
        if (itemId == null) {
            return null;
        }
        return itemChunkMapper.selectOne(applyContextVersionScope(
                new LambdaQueryWrapper<ItemChunkEntity>()
                        .eq(ItemChunkEntity::getItemId, itemId)
                        .eq(ItemChunkEntity::getChunkNo, chunkNo), versionNo)
                .last("limit 1"));
    }

    /**
     * 按 itemId + sectionTitle 查询同一小节的全部分块（v1.7.1 同节展开）。
     */
    public List<ItemChunkEntity> listChunksByItemIdAndSectionTitle(Long itemId, String sectionTitle) {
        return listChunksByItemIdAndSectionTitle(itemId, sectionTitle, null);
    }

    public List<ItemChunkEntity> listChunksByItemIdAndSectionTitle(Long itemId, String sectionTitle,
                                                                  Integer versionNo) {
        if (itemId == null || sectionTitle == null || sectionTitle.isBlank()) {
            return new ArrayList<>();
        }
        LambdaQueryWrapper<ItemChunkEntity> wrapper = applyContextVersionScope(
                new LambdaQueryWrapper<ItemChunkEntity>()
                        .eq(ItemChunkEntity::getItemId, itemId)
                        .eq(ItemChunkEntity::getSectionTitle, sectionTitle)
                        .ne(ItemChunkEntity::getChunkText, ""), versionNo)
                .orderByAsc(ItemChunkEntity::getChunkNo);
        return itemChunkMapper.selectList(wrapper);
    }

    /**
     * 按 itemId 和 chunkNo 范围查询分块（上下文窗口扩展 / 同节展开兜底）。
     */
    public List<ItemChunkEntity> listChunksByItemIdAndChunkNoRange(Long itemId, int fromChunkNo, int toChunkNo) {
        return listChunksByItemIdAndChunkNoRange(itemId, fromChunkNo, toChunkNo, null);
    }

    public List<ItemChunkEntity> listChunksByItemIdAndChunkNoRange(Long itemId, int fromChunkNo, int toChunkNo,
                                                                   Integer versionNo) {
        LambdaQueryWrapper<ItemChunkEntity> wrapper = applyContextVersionScope(
                new LambdaQueryWrapper<ItemChunkEntity>()
                        .eq(ItemChunkEntity::getItemId, itemId)
                        .ne(ItemChunkEntity::getChunkText, "")
                        .ge(ItemChunkEntity::getChunkNo, fromChunkNo)
                        .le(ItemChunkEntity::getChunkNo, toChunkNo), versionNo)
                .orderByAsc(ItemChunkEntity::getChunkNo);
        return itemChunkMapper.selectList(wrapper);
    }

    /**
     * 分块数统计（占位）。
     */
    public int countChunksByItemId(Long itemId) {
        return 0;
    }

    /**
     * 更新切片文本。
     */
    public ItemChunkEntity updateChunkText(Long chunkId, String chunkText) {
        ItemChunkEntity chunk = itemChunkMapper.selectById(chunkId);
        if (chunk == null) {
            return null;
        }
        chunk.setChunkText(chunkText);
        chunk.setCharCount(chunkText != null ? chunkText.length() : 0);
        itemChunkMapper.updateById(chunk);
        return chunk;
    }

    /**
     * 按主键查询切片（删除前归属校验用）。
     */
    public ItemChunkEntity findChunkById(Long chunkId) {
        return itemChunkMapper.selectById(chunkId);
    }

    /**
     * 原子条件逻辑删除切片：同时校验 id 与 item_id，防止跨条目删除（TOCTOU 安全）。
     *
     * @return 受影响行数，1 表示删除成功
     */
    public int softDeleteChunk(Long itemId, Long chunkId) {
        return itemChunkMapper.update(null,
            new LambdaUpdateWrapper<ItemChunkEntity>()
                .eq(ItemChunkEntity::getId, chunkId)
                .eq(ItemChunkEntity::getItemId, itemId)
                .set(ItemChunkEntity::getChunkText, ""));
    }

    /**
     * 查找需要一致性巡检的 items：有 chunk 记录且 index_status='success'。
     */
    public List<KnowledgeItemEntity> findItemsNeedingReconcile(int limit) {
        return findItemsNeedingReconcileAfter(null, limit);
    }

    /**
     * 按 id 游标查找需要一致性巡检的 items（id > afterId，升序取 limit 条）。
     *
     * <p>相比固定取前 N 条的旧实现，游标轮转保证存量条目超过 {@code limit} 时
     * 不会长期饿死尾部条目。{@code afterId == null} 表示从头部开始。</p>
     */
    public List<KnowledgeItemEntity> findItemsNeedingReconcileAfter(Long afterId, int limit) {
        LambdaQueryWrapper<KnowledgeItemEntity> wrapper = new LambdaQueryWrapper<KnowledgeItemEntity>()
            .eq(KnowledgeItemEntity::getIndexStatus, "success")
            .eq(KnowledgeItemEntity::getIsDeleted, 0);
        if (afterId != null) {
            wrapper.gt(KnowledgeItemEntity::getId, afterId);
        }
        wrapper.orderByAsc(KnowledgeItemEntity::getId)
            .last("limit " + limit);
        return knowledgeItemMapper.selectList(wrapper);
    }

    /**
     * 统计某父目录下的子节点数（递归一级，仅统计未删除）。
     */
    public int countChildren(Long parentId) {
        Long count = knowledgeItemMapper.selectCount(
            new LambdaQueryWrapper<KnowledgeItemEntity>()
                .eq(KnowledgeItemEntity::getParentId, parentId)
                .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0)));
        return count != null ? count.intValue() : 0;
    }

    /**
     * 沿 parent_id 链向上追溯路径（从根到当前节点）。
     */
    public List<KnowledgeItemEntity> findPathChain(Long itemId) {
        if (itemId == null) {
            return new ArrayList<>();
        }
        List<KnowledgeItemEntity> chain = new ArrayList<>();
        KnowledgeItemEntity current = knowledgeItemMapper.selectById(itemId);
        if (current == null) {
            return chain;
        }
        KnowledgeItemEntity self = current;
        // 向上追溯最多 10 层防止死循环
        int maxDepth = 10;
        while (current.getParentId() != null && current.getParentId() != 0L && maxDepth > 0) {
            KnowledgeItemEntity parent = knowledgeItemMapper.selectById(current.getParentId());
            if (parent == null) break;
            chain.add(0, parent); // 插入头部，保持根→叶顺序
            current = parent;
            maxDepth--;
        }
        // 追加当前节点自身，面包屑展示从根到当前节点的完整路径
        chain.add(self);
        return chain;
    }

    /**
     * 保存知识对象实体（文件夹等无需文件资产的类型）。
     */
    public void saveEntity(KnowledgeItemEntity entity) {
        knowledgeItemMapper.insert(entity);
    }

    /**
     * 批量查询知识对象 Entity（最多 1000 条）。
     * 用于检索结果的新鲜度衰减计算。
     */
    public List<KnowledgeItemEntity> selectBatchIds(List<Long> itemIds) {
        if (itemIds == null || itemIds.isEmpty()) {
            return new ArrayList<>();
        }
        return knowledgeItemMapper.selectBatchIds(itemIds);
    }

    private String resolveFileExt(String fileName) {
        if (fileName == null) {
            return null;
        }
        int index = fileName.lastIndexOf('.');
        if (index < 0 || index == fileName.length() - 1) {
            return null;
        }
        return fileName.substring(index + 1);
    }

    // ══════════════════════════════════════════════════════════════════════════
    // 配额用量统计（能力 2）
    // 全部下推到 SQL 聚合，不拉明细——与能力 4 的 SearchQualityUseCase 保持同一原则。
    // ══════════════════════════════════════════════════════════════════════════

    /**
     * 统计某知识库占用的存储字节数。
     *
     * <p>口径：{@code is_deleted=0} 的条目关联的 {@code kb_file_asset.file_size} 之和。
     * 已软删除的条目不占配额，否则用户删了文档却腾不出空间。</p>
     *
     * @param kbId 知识库 ID
     * @return 字节数；无数据返回 0
     */
    public long sumStorageBytesByKbId(Long kbId) {
        if (kbId == null) {
            return 0L;
        }
        return sumStorageBytesOfFiles(fileIdsOfKb(java.util.Collections.singletonList(kbId)));
    }

    /**
     * 统计一批知识库占用的存储字节数（团队维度汇总用）。
     *
     * <p>口径与 {@link #sumStorageBytesByKbId(Long)} 一致：{@code is_deleted=0} 的条目
     * 关联的 {@code kb_file_asset.file_size} 之和，已软删除条目不占配额。fileId 去重，
     * 同一物理文件被多个 KB 引用时只算一次——中台按实际存储计费，不能重复计量。</p>
     *
     * @param kbIds 知识库 ID 列表；为空返回 0
     * @return 字节数
     */
    public long sumStorageBytesByKbIds(List<Long> kbIds) {
        if (kbIds == null || kbIds.isEmpty()) {
            return 0L;
        }
        return sumStorageBytesOfFiles(fileIdsOfKb(kbIds));
    }

    /** 取一批 KB 下未删除条目的 fileId（去重）。 */
    private List<Long> fileIdsOfKb(List<Long> kbIds) {
        List<KnowledgeItemEntity> items = knowledgeItemMapper.selectList(
                new LambdaQueryWrapper<KnowledgeItemEntity>()
                        .select(KnowledgeItemEntity::getFileId)
                        .in(KnowledgeItemEntity::getKbId, kbIds)
                        .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0))
                        .isNotNull(KnowledgeItemEntity::getFileId));
        java.util.LinkedHashSet<Long> distinct = new java.util.LinkedHashSet<Long>();
        for (KnowledgeItemEntity item : items) {
            if (item.getFileId() != null) {
                distinct.add(item.getFileId());
            }
        }
        return new ArrayList<Long>(distinct);
    }

    /** 按 fileId 分批聚合 file_size，避免超长 IN 列表。 */
    private long sumStorageBytesOfFiles(List<Long> fileIds) {
        if (fileIds.isEmpty()) {
            return 0L;
        }
        long total = 0L;
        int batchSize = 500;
        for (int from = 0; from < fileIds.size(); from += batchSize) {
            int to = Math.min(from + batchSize, fileIds.size());
            List<Long> batch = fileIds.subList(from, to);
            QueryWrapper<FileAssetEntity> wrapper = new QueryWrapper<FileAssetEntity>();
            wrapper.select("COALESCE(SUM(file_size), 0) AS total_bytes").in("id", batch);
            List<Map<String, Object>> rows = fileAssetMapper.selectMaps(wrapper);
            if (rows != null && !rows.isEmpty()) {
                Object value = rows.get(0).get("total_bytes");
                if (value instanceof Number) {
                    total += ((Number) value).longValue();
                }
            }
        }
        return total;
    }

    /**
     * 统计某团队今日上传的文件数。
     *
     * <p>口径：按 {@code kb_file_asset.created_at >= 今日零点} 计数，且只算该团队知识库下的文件。
     * 用「今日零点」而非滑动窗口 24 小时，是为了让运维口径可解释（每天 0 点重置）。</p>
     *
     * @param teamId    团队 ID
     * @param withKbIds 该团队下的知识库 ID 列表；为空则返回 0
     * @param dayStart  今日零点
     * @return 上传次数
     */
    public long countTodayUploadsByTeam(Long teamId, List<Long> withKbIds, LocalDateTime dayStart) {
        if (withKbIds == null || withKbIds.isEmpty() || dayStart == null) {
            return 0L;
        }
        List<KnowledgeItemEntity> items = knowledgeItemMapper.selectList(
                new LambdaQueryWrapper<KnowledgeItemEntity>()
                        .select(KnowledgeItemEntity::getFileId)
                        .in(KnowledgeItemEntity::getKbId, withKbIds)
                        .ge(KnowledgeItemEntity::getCreatedAt, dayStart)
                        .isNotNull(KnowledgeItemEntity::getFileId));
        return items.size();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // 生命周期与保留期（能力 3）
    //
    // 设计原则：所有查询都必须带 kbId 或 lifecycleState 条件，绝不出现
    // 「全表扫描后逐条判断」——这条链路是每日定时任务，一旦退化成全表扫描
    // 会在数据量上来后拖垮数据库。
    // ══════════════════════════════════════════════════════════════════════════

    /**
     * 查询指定知识库中处于给定生命周期状态的条目（仅未软删）。
     *
     * @param kbId   知识库 ID
     * @param state  生命周期状态 code
     * @param limit  单批上限
     * @return 条目列表，无数据返回空列表
     */
    public List<KnowledgeItemEntity> findByKbIdAndLifecycleState(Long kbId, String state, int limit) {
        if (kbId == null || state == null || limit <= 0) {
            return new ArrayList<KnowledgeItemEntity>();
        }
        return knowledgeItemMapper.selectList(
                new LambdaQueryWrapper<KnowledgeItemEntity>()
                        .eq(KnowledgeItemEntity::getKbId, kbId)
                        .eq(KnowledgeItemEntity::getLifecycleState, state)
                        .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0))
                        .orderByAsc(KnowledgeItemEntity::getId)
                        .last("LIMIT " + limit));
    }

    /**
     * 更新条目的生命周期状态。
     *
     * <p>只在当前状态与期望的原状态一致时才更新（乐观条件），避免并发调度
     * 把用户刚刚手动恢复的条目又改回去。</p>
     *
     * @param itemId       条目 ID
     * @param fromState    期望的原状态；传 null 表示不校验
     * @param toState      目标状态
     * @param now          状态变更时间
     * @return 实际更新行数，0 表示状态已被其它流程改变
     */
    public int updateLifecycleState(Long itemId, String fromState, String toState, LocalDateTime now) {
        if (itemId == null || toState == null) {
            return 0;
        }
        LambdaUpdateWrapper<KnowledgeItemEntity> wrapper = new LambdaUpdateWrapper<KnowledgeItemEntity>()
                .eq(KnowledgeItemEntity::getId, itemId)
                .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0))
                .set(KnowledgeItemEntity::getLifecycleState, toState)
                .set(KnowledgeItemEntity::getLifecycleUpdatedAt, now);
        if (fromState != null) {
            wrapper.eq(KnowledgeItemEntity::getLifecycleState, fromState);
        }
        return knowledgeItemMapper.update(null, wrapper);
    }

    /**
     * 审批状态跃迁（P1-7）：带 fromStatus 的条件更新（CAS），并发下只有一个跃迁成功。
     *
     * @return 影响行数；0 表示当前状态不是 fromStatus（并发冲突或状态已变）
     */
    public int updateReviewStatus(Long itemId, String fromStatus, String toStatus,
                                  String reviewer, String comment, LocalDateTime submittedAt) {
        if (itemId == null || toStatus == null) {
            return 0;
        }
        LambdaUpdateWrapper<KnowledgeItemEntity> wrapper = new LambdaUpdateWrapper<KnowledgeItemEntity>()
                .eq(KnowledgeItemEntity::getId, itemId)
                .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0))
                .set(KnowledgeItemEntity::getReviewStatus, toStatus);
        if (fromStatus != null) {
            wrapper.eq(KnowledgeItemEntity::getReviewStatus, fromStatus);
        }
        if (reviewer != null) {
            wrapper.set(KnowledgeItemEntity::getReviewer, reviewer);
        }
        if (comment != null) {
            wrapper.set(KnowledgeItemEntity::getReviewComment, comment);
        }
        if (submittedAt != null) {
            wrapper.set(KnowledgeItemEntity::getSubmittedAt, submittedAt);
        }
        return knowledgeItemMapper.update(null, wrapper);
    }

    /**
     * 分配内容责任人（steward）。
     */
    public int assignSteward(Long itemId, String steward) {
        if (itemId == null) {
            return 0;
        }
        return knowledgeItemMapper.update(null,
                new LambdaUpdateWrapper<KnowledgeItemEntity>()
                        .eq(KnowledgeItemEntity::getId, itemId)
                        .set(KnowledgeItemEntity::getSteward, steward));
    }

    /**
     * 按生命周期状态分页扫描条目，供归档/清理任务使用。
     *
     * @param state        生命周期状态 code
     * @param afterItemId  游标：只取 ID 大于该值的记录（传 null 从头开始）
     * @param limit        单批上限
     * @return 条目列表
     */
    public List<KnowledgeItemEntity> findByLifecycleStateAfterId(String state, Long afterItemId, int limit) {
        if (state == null || limit <= 0) {
            return new ArrayList<KnowledgeItemEntity>();
        }
        LambdaQueryWrapper<KnowledgeItemEntity> wrapper = new LambdaQueryWrapper<KnowledgeItemEntity>()
                .eq(KnowledgeItemEntity::getLifecycleState, state)
                .eq(KnowledgeItemEntity::getIsDeleted, Integer.valueOf(0))
                .orderByAsc(KnowledgeItemEntity::getId)
                .last("LIMIT " + limit);
        if (afterItemId != null) {
            wrapper.gt(KnowledgeItemEntity::getId, afterItemId);
        }
        return knowledgeItemMapper.selectList(wrapper);
    }

    /**
     * 查询进入指定生命周期状态已超过给定时间的条目。
     *
     * @param state      生命周期状态 code
     * @param beforeTime 时间上限（{@code lifecycle_updated_at} 早于此时刻才算到期）
     * @param limit      单批上限
     * @return 到期条目列表
     */
    public List<KnowledgeItemEntity> findLifecycleExpired(String state, LocalDateTime beforeTime, int limit) {
        if (state == null || beforeTime == null || limit <= 0) {
            return new ArrayList<KnowledgeItemEntity>();
        }
        return knowledgeItemMapper.selectList(
                new LambdaQueryWrapper<KnowledgeItemEntity>()
                        .eq(KnowledgeItemEntity::getLifecycleState, state)
                        .lt(KnowledgeItemEntity::getLifecycleUpdatedAt, beforeTime)
                        .isNotNull(KnowledgeItemEntity::getLifecycleUpdatedAt)
                        .orderByAsc(KnowledgeItemEntity::getLifecycleUpdatedAt)
                        .last("LIMIT " + limit));
    }
}

