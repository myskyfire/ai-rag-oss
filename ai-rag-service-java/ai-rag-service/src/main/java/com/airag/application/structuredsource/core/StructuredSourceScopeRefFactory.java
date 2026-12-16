package com.airag.application.structuredsource.core;

import com.airag.application.structuredsource.model.StructuredSourceScope;
import org.springframework.stereotype.Component;

/**
 * 为所有模板派生统一且稳定的来源身份。
 *
 * <p>生成格式为 {@code {systemId}:kb-{kbId}:{sourceNamespace}:{upstreamSourceRef}}，并由其继续派生
 * 实体正文与图锚点的 sourceRef。该值同时参与条目身份、声明图隔离和恢复流程，禁止静默变更格式。</p>
 */
@Component
public class StructuredSourceScopeRefFactory {

    /**
     * 根据受信任的上游身份与注册命名空间创建来源范围。
     *
     * @param kbId 目标知识库 ID
     * @param systemId 已认证上游系统 ID
     * @param sourceNamespace 服务端授权的来源命名空间
     * @param upstreamSourceRef 上游稳定来源标识
     * @return 包含范围 sourceRef 的不可变上下文
     */
    public StructuredSourceScope create(Long kbId, String kbCode, String systemId, String sourceNamespace,
                                        String upstreamSourceRef) {
        String sourceRef = systemId + ":kb-" + kbCode + ":" + sourceNamespace + ":" + upstreamSourceRef;
        return new StructuredSourceScope(kbId, kbCode, systemId, sourceNamespace, upstreamSourceRef, sourceRef);
    }
}
