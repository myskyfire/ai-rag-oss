package com.airag.application.item;

import cn.hutool.core.io.IoUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.PageVO;
import com.airag.domain.faq.vo.ItemChunkVO;
import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.domain.item.vo.KnowledgeItemDetailVO;
import com.airag.infrastructure.entity.FileAssetEntity;
import com.airag.infrastructure.entity.ItemVersionEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.domain.item.port.ObjectStorage;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import jakarta.servlet.http.HttpServletResponse;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 知识对象查询用例。
 *
 * @author Copilot
 * @since 2026-06-24
 */
@Component
public class KnowledgeItemQueryUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(KnowledgeItemQueryUseCase.class);

    private final KnowledgeItemDomainService knowledgeItemDomainService;
    private final KnowledgeItemRepository knowledgeItemRepository;
    private final ObjectStorage objectStorage;

    /** 源文件预览预签名 URL 有效期（秒），默认 10 分钟。 */
    @Value("${rag.minio.preview-url-ttl-seconds:600}")
    private int previewUrlTtlSeconds;

    public KnowledgeItemQueryUseCase(KnowledgeItemDomainService knowledgeItemDomainService,
                                      KnowledgeItemRepository knowledgeItemRepository,
                                      ObjectStorage objectStorage) {
        this.knowledgeItemDomainService = knowledgeItemDomainService;
        this.knowledgeItemRepository = knowledgeItemRepository;
        this.objectStorage = objectStorage;
    }

    public KnowledgeItemDetailVO get(Long itemId) {
        return knowledgeItemDomainService.getItemDetail(itemId);
    }

    public List<KnowledgeItemDetailVO> list(Long kbId) {
        return knowledgeItemDomainService.listItemDetails(kbId);
    }

    /**
     * 带多条件的分页查询（G-6）。
     *
     * @param kbId            知识库 ID（可选）
     * @param knowledgeType   知识类型（可选）
     * @param sourceType      来源类型（可选）
     * @param status          状态（可选）
     * @param visibilityScope 可见范围（可选）
     * @param parentId        父目录 ID（可选）
     * @param keyword         标题关键字（可选）
     * @param pageNo          页码（从 1 开始）
     * @param pageSize        每页条数
     * @return 分页知识对象列表
     */
    public PageVO<KnowledgeItemDetailVO> listPage(Long kbId, String knowledgeType, String sourceType,
                                                   String status, String visibilityScope, Long parentId,
                                                   String keyword, Integer pageNo, Integer pageSize) {
        int pn = (pageNo != null && pageNo > 0) ? pageNo : 1;
        int ps = (pageSize != null && pageSize > 0) ? pageSize : 20;
        return knowledgeItemDomainService.listByFilter(
            kbId, knowledgeType, sourceType, status, visibilityScope, parentId, keyword, pn, ps);
    }

    /**
     * 发现知识库内可用的标签（用于 UI 标签管理页与 API/MCP ragListTags 工具）。
     *
     * <p>标签存于 kb_item.ext_attrs.tags，尚未有独立标签表，因此从知识库下未删除条目的
     * ext_attrs 聚合去重并统计每个标签的文档数。关键字过滤对标签名大小写不敏感。</p>
     *
     * @param kbId    知识库 ID
     * @param keyword 标签名关键字（可选，null/空表示不过滤）
     * @return 每项含 name / docCount，按 docCount 降序、name 升序排列
     */
    public List<Map<String, Object>> listTags(Long kbId, String keyword) {
        List<KnowledgeItemEntity> items = knowledgeItemRepository.findItemsByKbId(kbId);
        Map<String, Integer> countByName = new LinkedHashMap<>();
        for (KnowledgeItemEntity item : items) {
            for (String tag : extractTags(item.getExtAttrs())) {
                countByName.merge(tag, 1, Integer::sum);
            }
        }
        String kw = keyword == null ? "" : keyword.trim().toLowerCase();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map.Entry<String, Integer> e : countByName.entrySet()) {
            if (!kw.isEmpty() && !e.getKey().toLowerCase().contains(kw)) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", e.getKey());
            row.put("docCount", e.getValue());
            result.add(row);
        }
        result.sort(Comparator.comparingInt((Map<String, Object> m) -> (Integer) m.get("docCount")).reversed()
                .thenComparing(m -> String.valueOf(m.get("name"))));
        return result;
    }

    /** 从 ext_attrs.tags 解析标签列表（兼容 JSON 数组与逗号分隔字符串）。 */
    private List<String> extractTags(String extAttrsJson) {
        List<String> tags = new ArrayList<>();
        if (extAttrsJson == null || extAttrsJson.isBlank()) {
            return tags;
        }
        try {
            JSONObject obj = JSONUtil.parseObj(extAttrsJson);
            Object raw = obj.get("tags");
            if (raw instanceof JSONArray array) {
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
            LOGGER.warn("Failed to parse ext_attrs.tags, ignoring item. raw={}", extAttrsJson, e);
        }
        return tags;
    }

    /**
     * 获取知识对象源文件文本内容（用于页面预览）。
     *
     * <p>优先从 MinIO 读取原始文件；若无 objectKey 或 MinIO 对象不存在，
     * 则从分块表拼接 chunkText 作为兜底。</p>
     */
    public Map<String, Object> getRawContent(Long itemId) {
        KnowledgeItemDetailVO detail = knowledgeItemDomainService.getItemDetail(itemId);
        if (detail == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "知识对象不存在");
        }

        Map<String, Object> result = new LinkedHashMap<>();
        String fileName = detail.getFileName();
        result.put("fileName", fileName);
        result.put("itemTitle", detail.getItemTitle());

        // 二进制文件（PDF/PPT/Word/Excel/图片等）不能把原始字节当 UTF-8 文本读取，
        // 否则会返回乱码。这类文件：① 提供源文件预签名 URL 供前端真正渲染；
        // ② 同时保留解析后的分块文本拼接，作为不可渲染时的兜底与可复制文本。
        boolean binary = isBinaryFile(fileName, detail.getContentType());
        result.put("isBinary", binary);
        result.put("renderType", resolveRenderType(fileName, detail.getContentType()));
        if (binary) {
            attachSourceUrl(result, detail.getObjectKey());
        }
        if (!binary) {
            // 仅纯文本文件直接从 MinIO 读取并按 UTF-8 解码
            String objectKey = detail.getObjectKey();
            if (objectKey != null) {
                try (InputStream in = objectStorage.getObject(objectKey)) {
                    if (in != null) {
                        byte[] bytes = IoUtil.readBytes(in);
                        result.put("fileSize", bytes.length);
                        result.put("content", new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                        result.put("source", "minio");
                        return result;
                    }
                } catch (Exception e) {
                    LOGGER.warn("从 MinIO 读取文件失败 itemId={} objectKey={}, 回退到分块拼接", itemId, objectKey, e);
                }
            }
        }

        // 二进制文件，或文本文件 MinIO 不可用：从分块表拼接解析后的原文
        return buildChunksContent(itemId, result, "chunks");
    }

    /**
     * 从分块表拼接解析后的文本，作为原文预览。
     */
    private Map<String, Object> buildChunksContent(Long itemId, Map<String, Object> result, String source) {
        List<com.airag.infrastructure.entity.ItemChunkEntity> chunks =
                knowledgeItemRepository.listAllChunksByItemId(itemId);
        if (chunks.isEmpty()) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "文件不存在");
        }
        StringBuilder sb = new StringBuilder();
        java.util.List<Map<String, Object>> imageRefs = new java.util.ArrayList<>();
        for (com.airag.infrastructure.entity.ItemChunkEntity c : chunks) {
            String text = c.getChunkText();
            if (text != null && !text.isBlank()) {
                if (sb.length() > 0) {
                    sb.append("\n\n");
                }
                sb.append(text);
            }
            // 内嵌图片块：签名后作为 imageRefs 返回，供前端分页预览展示
            String objectKey = c.getImageObjectKey();
            if (objectKey != null && !objectKey.isBlank()) {
                try {
                    Map<String, Object> ref = new LinkedHashMap<>();
                    ref.put("page", c.getSourcePage());
                    ref.put("caption", c.getSectionTitle());
                    ref.put("url", objectStorage.presignedGetUrl(objectKey, previewUrlTtlSeconds));
                    imageRefs.add(ref);
                } catch (Exception e) {
                    LOGGER.warn("原文预览图片签名失败 objectKey={}", objectKey, e);
                }
            }
        }
        result.put("content", sb.toString());
        result.put("source", source);
        if (!imageRefs.isEmpty()) {
            result.put("imageRefs", imageRefs);
        }
        return result;
    }

    /**
     * 决定前端用什么渲染器：
     * <ul>
     *   <li>pdf：浏览器内嵌 PDF 查看器</li>
     *   <li>image：&lt;img&gt; 直接显示</li>
     *   <li>text：纯文本（含 markdown）</li>
     *   <li>office：PPT/Word/Excel，暂无 LibreOffice，前端走「按页/段落图文 + 下载」</li>
     * </ul>
     */
    static String resolveRenderType(String fileName, String contentType) {
        String name = fileName == null ? "" : fileName.toLowerCase();
        if (name.endsWith(".pdf")) {
            return "pdf";
        }
        if (name.matches(".*\\.(png|jpe?g|tiff?|bmp|gif|webp)$")) {
            return "image";
        }
        if (name.matches(".*\\.(ppt|pptx|doc|docx|xls|xlsx)$")) {
            return "office";
        }
        String ct = contentType == null ? "" : contentType.toLowerCase();
        if (ct.contains("pdf")) {
            return "pdf";
        }
        if (ct.startsWith("image/")) {
            return "image";
        }
        if (ct.contains("officedocument") || ct.contains("msword") || ct.contains("powerpoint") || ct.contains("excel")) {
            return "office";
        }
        return "text";
    }

    /**
     * 为二进制源文件生成短期预签名 URL，供前端真正渲染原件。
     * 签名失败不阻断原文接口——前端仍可回退到分块文本。
     */
    private void attachSourceUrl(Map<String, Object> result, String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            return;
        }
        try {
            result.put("sourceUrl", objectStorage.presignedGetUrl(objectKey, previewUrlTtlSeconds));
            result.put("source", "minio_presigned");
        } catch (Exception e) {
            LOGGER.warn("生成源文件预签名URL失败 objectKey={}, 前端将回退到分块文本", objectKey, e);
        }
    }

    /**
     * 依据文件名后缀（兜底看 contentType）判断是否为二进制文件。
     * 二进制文件不能按 UTF-8 解码为文本，必须走解析后的分块文本。
     */
    static boolean isBinaryFile(String fileName, String contentType) {
        String name = fileName == null ? "" : fileName.toLowerCase();
        String[] binaryExts = {".pdf", ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx",
                ".png", ".jpg", ".jpeg", ".tif", ".tiff", ".bmp", ".gif", ".webp"};
        for (String ext : binaryExts) {
            if (name.endsWith(ext)) {
                return true;
            }
        }
        String ct = contentType == null ? "" : contentType.toLowerCase();
        // 无文件名时用 contentType 兜底判断
        if (name.isEmpty()) {
            return ct.startsWith("image/")
                    || ct.contains("pdf")
                    || ct.contains("officedocument")
                    || ct.contains("msword")
                    || ct.contains("excel")
                    || ct.contains("powerpoint");
        }
        return false;
    }

    /**
     * 获取文件夹层级路径（面包屑）。
     */
    public List<KnowledgeItemDetailVO> getPathChain(Long itemId) {
        return knowledgeItemDomainService.getPathChain(itemId);
    }

    /**
     * 获取指定版本的知识对象原始文本内容（用于版本间 diff 对比）。
     *
     * <p>优先从版本的 fileId 查 MinIO 文件；若无 fileId 或无 MinIO 对象，则回退到当前分块拼接。</p>
     *
     * @param itemId    知识对象 ID
     * @param versionNo 版本号
     * @return 原始文本内容
     */
    public Map<String, Object> getVersionRawContent(Long itemId, String versionNo) {
        ItemVersionEntity version = knowledgeItemRepository.findVersion(itemId, versionNo);
        if (version == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "版本不存在: " + versionNo);
        }
        // 未生效的排期版本仅管理员/作者可预览，其他用户按"不存在"处理，不泄漏未生效内容。
        if ("scheduled".equals(version.getEffectiveState())
                && !knowledgeItemDomainService.canManageSchedule(itemId)) {
            throw new BizException(ErrorCodes.FORBIDDEN, "未生效版本仅作者或管理员可预览");
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("versionNo", version.getVersionNo());
        result.put("isBinary", false);

        // 首选：通过版本的 fileId 读取 MinIO 文件（仅纯文本）
        FileAssetEntity fileAsset = version.getFileId() == null ? null
                : knowledgeItemRepository.findFileAsset(version.getFileId());
        String versionFileName = fileAsset == null ? null : fileAsset.getFileName();
        boolean binary = isBinaryFile(versionFileName, null);
        result.put("isBinary", binary);
        result.put("renderType", resolveRenderType(versionFileName, null));
        if (binary && fileAsset != null) {
            attachSourceUrl(result, fileAsset.getObjectKey());
        }
        if (!binary && fileAsset != null && fileAsset.getObjectKey() != null) {
            try (InputStream in = objectStorage.getObject(fileAsset.getObjectKey())) {
                if (in != null) {
                    byte[] bytes = IoUtil.readBytes(in);
                    result.put("fileName", versionFileName);
                    result.put("fileSize", bytes.length);
                    result.put("content", new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                    result.put("source", "minio_version");
                    return result;
                }
            } catch (Exception e) {
                LOGGER.warn("从 MinIO 读取版本文件失败 itemId={} versionNo={} fileId={}, 回退到分块拼接",
                        itemId, versionNo, version.getFileId(), e);
            }
        }
        if (versionFileName != null) {
            result.put("fileName", versionFileName);
        }

        // 二进制文件，或文本文件 MinIO 不可用：从当前分块表拼接原文（近似，无法区分版本差异）
        return buildChunksContent(itemId, result, "chunks_fallback");
    }

    /**
     * 查询知识对象的分块列表。
     */
    public PageVO<ItemChunkVO> listChunks(Long itemId, int pageNo, int pageSize) {
        return knowledgeItemDomainService.listChunks(itemId, pageNo, pageSize);
    }
}