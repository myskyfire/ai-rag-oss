package com.airag.application.system;

import com.airag.application.search.MultimodalImageSupport;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 可动态配置项目录：把系统里"页面可改、改完即时生效"的配置项统一列出来，
 * 供平台管理员在页面上按类型就地修改，不再让用户盲填 key/value。
 *
 * <p>设计口径（刻意收紧，避免瞎设计）：
 * <ul>
 *   <li>只登记真正被业务代码读取、且走 {@link DynamicConfigService#setSwitch} 的项；
 *       没有任何读取方的 key 一律不列入，避免"改了也不生效"的假配置。</li>
 *   <li>元数据（名称/说明/类型/范围/单位）集中在本类，新增可配项只需加一条
 *       {@link ItemMeta}，前端目录自动出现，无需改页面。</li>
 *   <li>写入走 setSwitch（与热更新总闸解耦、开箱即用），按类型 + 范围校验，
 *       非法值直接拒绝，不写脏数据进 Redis。</li>
 * </ul>
 */
@Service
public class DynamicConfigCatalogService {

    /** 单张图片上限在目录里按 MB 展示/输入，落库仍存字节（与业务读取口径一致）。 */
    private static final long MB = 1024L * 1024L;

    private record ItemMeta(String key, String name, String description,
                            String type, String unit, String min, String max,
                            boolean scaledByMb) {}

    /**
     * 可配置项注册表。当前仅多模态问答 3 项——这是代码里唯一真正读取 setSwitch 的地方。
     * 其它能力均为静态 @Value，不支持页面热改，故不列入。
     */
    private static final List<ItemMeta> META = List.of(
        new ItemMeta(
            MultimodalImageSupport.SWITCH_ENABLED,
            "多模态图文问答",
            "开启后知识问答支持上传图片，需当前模型支持视觉能力；关闭时图片输入被忽略。",
            "boolean", "", null, null, false),
        new ItemMeta(
            MultimodalImageSupport.SWITCH_MAX_IMAGES,
            "单轮图片上限",
            "一次问答最多可携带的图片张数，防止一次请求塞入过多图片拖垮视觉模型。",
            "number", "张", "1", "20", false),
        new ItemMeta(
            MultimodalImageSupport.SWITCH_MAX_BYTES,
            "单张图片大小上限",
            "单张图片解码后的最大字节数，超过将被拒绝；页面按 MB 展示，落库换算为字节。",
            "number", "MB", "1", "200", true)
    );

    private final DynamicConfigService dynamicConfigService;
    private final MultimodalImageSupport multimodalImageSupport;

    public DynamicConfigCatalogService(DynamicConfigService dynamicConfigService,
                                       MultimodalImageSupport multimodalImageSupport) {
        this.dynamicConfigService = dynamicConfigService;
        this.multimodalImageSupport = multimodalImageSupport;
    }

    /** 可配置项目录（含当前生效值、配置文件默认值、是否已被页面覆盖）。 */
    public List<Map<String, Object>> list() {
        Map<String, Object> described = multimodalImageSupport.describeSwitches();
        List<Map<String, Object>> result = new ArrayList<>();
        for (ItemMeta meta : META) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("key", meta.key());
            item.put("name", meta.name());
            item.put("description", meta.description());
            item.put("type", meta.type());
            item.put("unit", meta.unit());
            item.put("min", meta.min());
            item.put("max", meta.max());
            @SuppressWarnings("unchecked")
            Map<String, Object> d = (Map<String, Object>) described.get(meta.key());
            if (d != null) {
                item.put("value", display(meta, String.valueOf(d.get("value"))));
                item.put("configDefault", display(meta, String.valueOf(d.get("configDefault"))));
                item.put("overridden", d.get("overridden"));
            }
            result.add(item);
        }
        return result;
    }

    /**
     * 修改一个可配置项：按注册表白名单 + 类型 + 范围校验后写入并广播，即时生效。
     *
     * @return 落库后的规范值（供前端回显）
     */
    public String set(String key, String value) {
        ItemMeta meta = META.stream().filter(m -> m.key().equals(key)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("不支持的配置项: " + key));
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("配置值不能为空");
        }
        String normalized = normalize(meta, value.trim());
        dynamicConfigService.setSwitch(key, normalized);
        return normalized;
    }

    /** 把页面输入按类型校验并规范化为落库值。 */
    private String normalize(ItemMeta meta, String value) {
        if ("boolean".equals(meta.type())) {
            if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) {
                throw new IllegalArgumentException("布尔配置只接受 true / false");
            }
            return value.toLowerCase();
        }
        // number：先按页面单位校验范围，再换算为落库值
        long numeric;
        try {
            numeric = Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("数值配置必须是整数");
        }
        if (numeric < Long.parseLong(meta.min()) || numeric > Long.parseLong(meta.max())) {
            throw new IllegalArgumentException(
                "配置值超出范围：" + meta.min() + " ~ " + meta.max() + " " + meta.unit());
        }
        return meta.scaledByMb() ? String.valueOf(numeric * MB) : String.valueOf(numeric);
    }

    /** 把落库值换算为页面展示值（仅 max-bytes 由字节转 MB）。 */
    private String display(ItemMeta meta, String raw) {
        if (!meta.scaledByMb() || raw == null) return raw;
        try {
            return String.valueOf(Long.parseLong(raw) / MB);
        } catch (NumberFormatException e) {
            return raw;
        }
    }
}
