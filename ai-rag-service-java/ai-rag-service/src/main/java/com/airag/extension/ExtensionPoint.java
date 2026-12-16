package com.airag.extension;

/**
 * 扩展点契约（L2 级扩展的最小约定）。
 *
 * <p>二开者若要新增一个可替换实现（如新的联网搜索provider、新的文档解析器），
 * 只需实现本接口并给出唯一 {@link #type()}，框架会自动发现它——无需改动主线代码。</p>
 *
 * <p>发现顺序（由 {@link ExtensionRegistry} 统一处理）：</p>
 * <ol>
 *   <li>Spring 容器内的 {@code @Component} Bean（内置实现）；</li>
 *   <li>classpath 上通过 {@code META-INF/services/} 声明的 SPI 实现（外部 jar）。</li>
 * </ol>
 *
 * <p>同名 type 冲突时，Spring 内置实现优先，外部实现被忽略并打日志告警，
 * 保证主线行为不会被第三方 jar 意外覆盖。</p>
 *
 * @author Copilot
 * @since 2026-12-16
 */
public interface ExtensionPoint {

    /**
     * 扩展实现的唯一类型标识（如 "tavily"、"searxng"）。
     * 注册表按此值索引，大小写不敏感。
     */
    String type();
}
