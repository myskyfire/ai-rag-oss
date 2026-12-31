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

    /** Python 任务消费并发度：每次 poll 从同一 hash 读取，页面改完秒级生效。 */
    public static final String SWITCH_TASK_MAX_CONCURRENT = "task.max-concurrent";
    public static final int TASK_MAX_CONCURRENT_DEFAULT = 2;
    public static final int TASK_MAX_CONCURRENT_MIN = 1;
    public static final int TASK_MAX_CONCURRENT_MAX = 16;

    /** Python 模型调用限流：并发上限 + QPS，Python 每次调用前从同一 hash 读取。 */
    public static final String SWITCH_MODEL_MAX_CONCURRENCY = "model.max-concurrency";
    public static final String SWITCH_MODEL_QPS = "model.qps";
    public static final int MODEL_LIMIT_DEFAULT = 0;   // 0 = 不限流
    public static final int MODEL_LIMIT_MIN = 0;
    public static final int MODEL_LIMIT_MAX = 1000;

    /** Python 任务消费轻量池并发度（enrich/sync 等轻量任务）。0 表示自动取任务并发度的一半（至少 1）。 */
    public static final String SWITCH_TASK_LIGHT_MAX_CONCURRENT = "task.light-max-concurrent";
    public static final int TASK_LIGHT_MAX_CONCURRENT_DEFAULT = 0;
    public static final int TASK_LIGHT_MAX_CONCURRENT_MIN = 0;
    public static final int TASK_LIGHT_MAX_CONCURRENT_MAX = 16;

    /** Python Embedding 批量请求大小（每个 embedding 请求携带的文本条数）。 */
    public static final String SWITCH_EMBEDDING_BATCH_SIZE = "embedding.batch-size";
    public static final int EMBEDDING_BATCH_SIZE_DEFAULT = 16;
    public static final int EMBEDDING_BATCH_SIZE_MIN = 1;
    public static final int EMBEDDING_BATCH_SIZE_MAX = 256;

    /** Java 多路召回并行线程池最大线程数（向量/BM25/标题/实体/标签各路并行执行）。 */
    public static final String SWITCH_SEARCH_RECALL_MAX_POOL_SIZE = "search.recall.max-pool-size";
    public static final int SEARCH_RECALL_MAX_POOL_SIZE_DEFAULT = 32;
    public static final int SEARCH_RECALL_MAX_POOL_SIZE_MIN = 1;
    public static final int SEARCH_RECALL_MAX_POOL_SIZE_MAX = 128;

    private record ItemMeta(String key, String name, String description,
                            String type, String unit, String min, String max,
                            boolean scaledByMb, String defaultValue) {}

    /**
     * 可配置项注册表。只登记真正有读取方的项，避免"改了也不生效"的假配置。
     * <ul>
     *   <li>多模态问答 3 项：值来自 {@link MultimodalImageSupport#describeSwitches()}；</li>
     *   <li>任务并发度：值来自 Redis 页面开关，Python worker 每次 poll 读取。</li>
     * </ul>
     */
    private static final List<ItemMeta> META = List.of(
        new ItemMeta(
            MultimodalImageSupport.SWITCH_ENABLED,
            "多模态图文问答",
            "开启后知识问答支持上传图片，需当前模型支持视觉能力；关闭时图片输入被忽略。",
            "boolean", "", null, null, false, null),
        new ItemMeta(
            MultimodalImageSupport.SWITCH_MAX_IMAGES,
            "单轮图片上限",
            "一次问答最多可携带的图片张数，防止一次请求塞入过多图片拖垮视觉模型。",
            "number", "张", "1", "20", false, null),
        new ItemMeta(
            MultimodalImageSupport.SWITCH_MAX_BYTES,
            "单张图片大小上限",
            "单张图片解码后的最大字节数，超过将被拒绝；页面按 MB 展示，落库换算为字节。",
            "number", "MB", "1", "200", true, null),
        new ItemMeta(
            SWITCH_TASK_MAX_CONCURRENT,
            "任务并发度",
            "单个 Python worker 同时执行的任务数；调大提升批量导入吞吐，但会加大模型与向量库压力，按配额调整。修改后下一次任务轮询生效，无需重启。",
            "number", "个",
            String.valueOf(TASK_MAX_CONCURRENT_MIN), String.valueOf(TASK_MAX_CONCURRENT_MAX),
            false, String.valueOf(TASK_MAX_CONCURRENT_DEFAULT)),
        new ItemMeta(
            SWITCH_MODEL_MAX_CONCURRENCY,
            "模型并发上限",
            "单个模型同时进行的调用数上限，按模型与副本数跨实例生效，防止打爆供应商配额或触发 429。0 表示不限；多副本部署时按总配额除以副本数估算。",
            "number", "路",
            String.valueOf(MODEL_LIMIT_MIN), String.valueOf(MODEL_LIMIT_MAX),
            false, String.valueOf(MODEL_LIMIT_DEFAULT)),
        new ItemMeta(
            SWITCH_MODEL_QPS,
            "模型 QPS 上限",
            "单个模型每秒最大请求数，按模型跨实例生效，与并发上限独立、可同时配置。0 表示不限；按供应商给的 QPS 配额设置。",
            "number", "次/秒",
            String.valueOf(MODEL_LIMIT_MIN), String.valueOf(MODEL_LIMIT_MAX),
            false, String.valueOf(MODEL_LIMIT_DEFAULT)),
        new ItemMeta(
            SWITCH_TASK_LIGHT_MAX_CONCURRENT,
            "轻量任务并发度",
            "enrich/sync 等轻量任务的并发数；0 表示自动取「任务并发度」的一半（至少 1）。修改后下一次任务轮询生效，无需重启。",
            "number", "个",
            String.valueOf(TASK_LIGHT_MAX_CONCURRENT_MIN), String.valueOf(TASK_LIGHT_MAX_CONCURRENT_MAX),
            false, String.valueOf(TASK_LIGHT_MAX_CONCURRENT_DEFAULT)),
        new ItemMeta(
            SWITCH_EMBEDDING_BATCH_SIZE,
            "Embedding 批大小",
            "每次 Embedding 请求携带的文本条数；调大减少请求次数提升吞吐，过大可能触发供应商单请求上限。修改后下一次入库/查询批量向量化生效，无需重启。",
            "number", "条",
            String.valueOf(EMBEDDING_BATCH_SIZE_MIN), String.valueOf(EMBEDDING_BATCH_SIZE_MAX),
            false, String.valueOf(EMBEDDING_BATCH_SIZE_DEFAULT)),
        new ItemMeta(
            SWITCH_SEARCH_RECALL_MAX_POOL_SIZE,
            "召回并行线程池大小",
            "Java 多路召回（向量/BM25/标题/实体/标签）并行执行线程池的最大线程数；按并发查询量调整，修改后下一次召回自动调整线程池，无需重启。",
            "number", "线程",
            String.valueOf(SEARCH_RECALL_MAX_POOL_SIZE_MIN), String.valueOf(SEARCH_RECALL_MAX_POOL_SIZE_MAX),
            false, String.valueOf(SEARCH_RECALL_MAX_POOL_SIZE_DEFAULT))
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
            } else if (meta.defaultValue() != null) {
                // 简单页面开关型配置项：值直接来自 Redis（getSwitch 开箱即用、不依赖热更新总闸）。
                String effective = dynamicConfigService.getSwitch(meta.key(), meta.defaultValue());
                item.put("value", effective);
                item.put("configDefault", meta.defaultValue());
                item.put("overridden", !meta.defaultValue().equals(effective));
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
