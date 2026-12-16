package com.airag.controller;

import com.airag.application.tag.TagUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识库标签集合管理接口（元数据体系方案 §5.4）。
 *
 * <p>写操作（创建/修改/删除/批量打标）遵循团队 KB 权限体系：由网关层 sa-token 鉴权，
 * 与 KB 配置更新同域。标签本身存 kb_tag 字典，文档上的标签存 ext_attrs.tags。</p>
 */
@RestController
@RequestMapping("/rag/kbs/{kbId}/tags")
public class KbTagController {

    private static final Logger LOGGER = LoggerFactory.getLogger(KbTagController.class);

    private final TagUseCase tagUseCase;

    public KbTagController(TagUseCase tagUseCase) {
        this.tagUseCase = tagUseCase;
    }

    /** 列出标签（含 ID/颜色/描述/文档数），可按名称关键字过滤。 */
    @GetMapping
    public ApiResponse<Map<String, Object>> list(@PathVariable("kbId") Long kbId,
                                                  @RequestParam(value = "keyword", required = false) String keyword) {
        List<Map<String, Object>> tags = tagUseCase.list(kbId, keyword);
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("list", tags);
        data.put("total", tags.size());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }

    /** 创建标签。body: {name, color?, description?, sortOrder?} */
    @PostMapping
    public ApiResponse<Map<String, Object>> create(@PathVariable("kbId") Long kbId,
                                                    @RequestBody Map<String, Object> body) {
        Map<String, Object> tag = tagUseCase.create(
                kbId,
                str(body.get("name")),
                str(body.get("color")),
                str(body.get("description")),
                intVal(body.get("sortOrder")));
        return ApiResponse.success(tag, TraceIdHolder.getOrCreate());
    }

    /** 修改标签。body 可含 name/color/description/sortOrder（仅非 null 字段更新）。 */
    @PutMapping("/{tagId}")
    public ApiResponse<Map<String, Object>> update(@PathVariable("kbId") Long kbId,
                                                    @PathVariable("tagId") Long tagId,
                                                    @RequestBody Map<String, Object> body) {
        Map<String, Object> tag = tagUseCase.update(
                kbId, tagId,
                str(body.get("name")),
                str(body.get("color")),
                str(body.get("description")),
                intValOrNull(body.get("sortOrder")));
        return ApiResponse.success(tag, TraceIdHolder.getOrCreate());
    }

    /** 删除标签（仅删字典项，历史文档 ext_attrs.tags 保留，不影响检索）。 */
    @DeleteMapping("/{tagId}")
    public ApiResponse<Void> delete(@PathVariable("kbId") Long kbId,
                                    @PathVariable("tagId") Long tagId) {
        tagUseCase.delete(kbId, tagId);
        LOGGER.info("【标签】删除 | kbId={} | tagId={}", kbId, tagId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    private static String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static Integer intVal(Object v) {
        Integer i = intValOrNull(v);
        return i == null ? 0 : i;
    }

    private static Integer intValOrNull(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(v));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
