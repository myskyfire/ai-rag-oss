package com.airag.domain.search.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 答案输出脱敏配置属性。
 *
 * <p>从 {@code rag.output-desensitization} 段读取。默认开启、{@code warn} 模式：
 * 只记录命中类型与数量、不改写正文；确认误报可控后切 {@code mask} 真正打码。</p>
 *
 * @author RAG Team
 * @since 2026-12-18
 */
@Component
@ConfigurationProperties(prefix = "rag.output-desensitization")
public class OutputDesensitizationProperties {

    /** 总开关，默认开启（命中只记录不改正文，零侵入）。 */
    private boolean enabled = true;

    /** 处理模式：warn（只记录）/ mask（打码），任何其他值按 warn 处理。 */
    private String mode = "warn";

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }
}
