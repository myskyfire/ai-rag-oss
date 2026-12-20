package com.airag.application.mcp;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.identity.model.UnifiedIdentity;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * MCP 工具能力守卫（V1.72 团队级 Key 细粒度权限）。
 *
 * <p>每个 {@code @Tool} 方法声明所需能力，调用前经本守卫校验：
 * <ul>
 *   <li>内部登录用户 / 存量 JWT（无能力声明）→ 全放行，行为不变；</li>
 *   <li>全权限 key（full_access）→ 放行；</li>
 *   <li>受限 key → 按 capabilities 清单判定，缺失则 403 拒绝。</li>
 * </ul>
 *
 * <p>能力判定委托 {@link UnifiedIdentity#hasCapability(String)}，与鉴权拦截器注入的能力清单一致。</p>
 */
@Component
public class ApiKeyCapabilityGuard {

    private static final Logger LOGGER = LoggerFactory.getLogger(ApiKeyCapabilityGuard.class);

    private final UnifiedIdentityProvider identityProvider;

    public ApiKeyCapabilityGuard(UnifiedIdentityProvider identityProvider) {
        this.identityProvider = identityProvider;
    }

    /** 校验当前身份是否具备指定能力，缺失时抛 403。 */
    public void require(String capability) {
        UnifiedIdentity identity = identityProvider.getCurrentIdentity();
        if (identity == null) {
            // 无身份：MCP 端点已由拦截器 fail-closed 挡住；此处保守放行避免影响内部直连调用。
            return;
        }
        if (identity.hasCapability(capability)) {
            return;
        }
        LOGGER.warn("【MCP能力校验】拒绝 | capability={} | keyId={} | teamId={} | capabilities={}",
                capability, identity.getBoundKeyId(), identity.getInternalTeamId(),
                identity.getApiKeyCapabilities());
        throw new BizException(ErrorCodes.FORBIDDEN,
                "当前 API Key 缺少能力: " + capability);
    }
}
