package com.airag.extension;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 通用扩展点注册表（L2「实现扩展点」级的统一发现机制）。
 *
 * <p>把"Spring 内置 Bean"与"外部 jar 的 SPI 实现"汇聚到一张按 type 索引的表：
 * 二开者新增实现有两条路——① 在本工程内加 {@code @Component}（编译进主线）；
 * ② 打成独立 jar，在 {@code META-INF/services/} 声明实现类（零改主线、运行期加载）。</p>
 *
 * <p>冲突策略：内置 Bean 优先，外部 SPI 后出现同名 type 时忽略并告警，
 * 避免第三方 jar 意外覆盖主线行为。需要显式覆盖时可调用
 * {@link #register(ExtensionPoint)}（运行时后注册者覆盖）。</p>
 *
 * <p>本类不依赖 Spring，可独立单测；Spring 侧只需把容器里的 Bean 列表传入构造器。</p>
 *
 * @param <T> 扩展点接口类型，须继承 {@link ExtensionPoint}
 * @author Copilot
 * @since 2026-12-16
 */
public class ExtensionRegistry<T extends ExtensionPoint> {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExtensionRegistry.class);

    private final Class<T> extensionType;
    private final Map<String, T> extensions = new LinkedHashMap<>();
    /** 记录每个实现的来源，便于管理页/诊断接口展示。 */
    private final Map<String, String> sources = new LinkedHashMap<>();

    public ExtensionRegistry(Class<T> extensionType) {
        this(extensionType, List.of());
    }

    /**
     * @param extensionType SPI 接口类型（如 WebSearchProvider.class）
     * @param springBeans   Spring 容器中该接口的所有实现，优先于 SPI 外部实现
     */
    public ExtensionRegistry(Class<T> extensionType, Iterable<T> springBeans) {
        if (extensionType == null) {
            throw new IllegalArgumentException("extensionType must not be null");
        }
        this.extensionType = extensionType;
        if (springBeans != null) {
            for (T bean : springBeans) {
                doRegister(bean, "spring");
            }
        }
        for (T spi : ServiceLoader.load(extensionType)) {
            doRegister(spi, "spi");
        }
        LOGGER.info("【扩展点】注册完成 | type={} | count={} | impls={}",
                extensionType.getSimpleName(), extensions.size(), extensions.keySet());
    }

    private void doRegister(T impl, String source) {
        if (impl == null) {
            return;
        }
        String type = impl.type();
        if (type == null || type.isBlank()) {
            LOGGER.warn("【扩展点】忽略无 type 的实现 | type={} | impl={}", extensionType.getSimpleName(),
                    impl.getClass().getName());
            return;
        }
        String key = type.toLowerCase();
        if (extensions.containsKey(key)) {
            LOGGER.warn("【扩展点】type 冲突，保留已有实现 | type={} | kept={} | ignored={}",
                    type, extensions.get(key).getClass().getName(), impl.getClass().getName());
            return;
        }
        extensions.put(key, impl);
        sources.put(key, source);
    }

    /** 运行时显式注册（后注册者覆盖同名 type），用于动态扩展或测试。 */
    public void register(T impl) {
        if (impl == null || impl.type() == null || impl.type().isBlank()) {
            return;
        }
        String key = impl.type().toLowerCase();
        extensions.put(key, impl);
        sources.put(key, "runtime");
    }

    public T get(String type) {
        if (type == null) {
            return null;
        }
        return extensions.get(type.toLowerCase());
    }

    public boolean contains(String type) {
        return get(type) != null;
    }

    /** 所有已注册实现的类型标识（用于管理页下拉、诊断）。 */
    public Collection<String> types() {
        return List.copyOf(extensions.keySet());
    }

    public Collection<T> all() {
        return List.copyOf(extensions.values());
    }

    public String sourceOf(String type) {
        return type == null ? null : sources.get(type.toLowerCase());
    }

    public int size() {
        return extensions.size();
    }

    /** 诊断快照：type -> 实现类全名 + 来源。 */
    public Map<String, String> describe() {
        Map<String, String> result = new LinkedHashMap<>();
        for (String key : extensions.keySet()) {
            result.put(key, extensions.get(key).getClass().getName() + " (" + sources.get(key) + ")");
        }
        return result;
    }
}
