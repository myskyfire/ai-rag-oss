package com.airag.framework.auth.service;

import com.airag.framework.auth.config.AppConfigProvider;
import com.airag.framework.auth.config.CrossSystemProperties;
import com.airag.framework.config.SecretKeyRingHolder;
import com.airag.infrastructure.entity.SysAppActorEntity;
import com.airag.infrastructure.entity.SysAppEntity;
import com.airag.infrastructure.entity.SysAppIdentityEntity;
import com.airag.infrastructure.repository.ApiKeyRepository;
import com.airag.infrastructure.repository.SysAppActorRepository;
import com.airag.infrastructure.repository.SysAppIdentityRepository;
import com.airag.infrastructure.repository.SysAppRepository;
import java.util.ArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

/**
 * 接入应用配置来源：DB 优先、properties 回退（接入应用管理方案 §4.1 唯一改动点）。
 *
 * <p>把 sys_app / sys_app_actor / sys_app_identity 三张表的数据转换成现有的
 * {@link CrossSystemProperties.SystemConfig} 结构，喂给 ServiceTokenIssuer / CrossSystemAuthInterceptor
 * 等既有链路，鉴权代码零改动。数据库无对应应用时回退到静态 properties，保证存量调用方零迁移。</p>
 *
 * <p>标记为 {@link Primary}：注入 {@link AppConfigProvider} 时优先用本实现；
 * {@link CrossSystemProperties} 作为保底实现仍存在，避免无 DB 环境启动失败。</p>
 */
@Service
@Primary
public class AppRegistryService implements AppConfigProvider {

    private static final Logger LOGGER = LoggerFactory.getLogger(AppRegistryService.class);

    private final SysAppRepository appRepository;
    private final SysAppIdentityRepository identityRepository;
    private final SysAppActorRepository actorRepository;
    private final CrossSystemProperties properties;

    @Autowired(required = false)
    private ApiKeyRepository apiKeyRepository;

    public AppRegistryService(SysAppRepository appRepository,
                              SysAppIdentityRepository identityRepository,
                              SysAppActorRepository actorRepository,
                              CrossSystemProperties properties) {
        this.appRepository = appRepository;
        this.identityRepository = identityRepository;
        this.actorRepository = actorRepository;
        this.properties = properties;
    }

    @Override
    public CrossSystemProperties.SystemConfig findByClientId(String clientId) {
        SysAppEntity app = appRepository.findByClientId(clientId);
        if (app != null && isUsable(app)) {
            return toSystemConfig(app);
        }
        return properties.findByClientId(clientId);
    }

    @Override
    public CrossSystemProperties.SystemConfig findBySystemId(String systemId) {
        SysAppEntity app = appRepository.findBySystemId(systemId);
        if (app != null && isUsable(app)) {
            return toSystemConfig(app);
        }
        return properties.findBySystemId(systemId);
    }

    @Override
    public boolean isAllowed(String systemId) {
        SysAppEntity app = appRepository.findBySystemId(systemId);
        if (app != null) {
            // disabled 应用直接拒绝（fail-closed），即便 properties 里有同名配置
            return isUsable(app);
        }
        return properties.isAllowed(systemId);
    }

    @Override
    public String resolveJwtSecret(String systemId) {
        SysAppEntity app = appRepository.findBySystemId(systemId);
        if (app != null && app.getJwtSecretRef() != null && !app.getJwtSecretRef().isBlank()) {
            try {
                byte[] key = SecretKeyRingHolder.get().getKey(app.getJwtSecretRef());
                return java.util.Base64.getEncoder().encodeToString(key);
            } catch (Exception e) {
                LOGGER.error("【接入应用】解析 jwt_secret_ref 失败，拒绝签发 | systemId={} | ref={}",
                        systemId, app.getJwtSecretRef(), e);
                return null;
            }
        }
        return properties.resolveJwtSecret(systemId);
    }

    /** 应用可用：active 且绑定的 API Key 未被撤销/过期（绑定 key 撤销即切断接入）。 */
    private boolean isUsable(SysAppEntity app) {
        if (!"active".equals(app.getStatus())) {
            return false;
        }
        if (app.getApiKeyId() != null && apiKeyRepository != null) {
            var key = apiKeyRepository.findById(app.getApiKeyId());
            if (key == null || !"active".equals(key.getStatus())
                    || ApiKeyRepository.isExpired(key, java.time.LocalDateTime.now())) {
                LOGGER.warn("【接入应用】绑定的 API Key 无效，拒绝接入 | systemId={} | keyId={}",
                        app.getSystemId(), app.getApiKeyId());
                return false;
            }
        }
        return true;
    }

    /** DB 应用 → SystemConfig（结构不变，喂给现有签发/验签链路）。 */
    private CrossSystemProperties.SystemConfig toSystemConfig(SysAppEntity app) {
        CrossSystemProperties.SystemConfig cfg = new CrossSystemProperties.SystemConfig();
        cfg.setSystemId(app.getSystemId());
        cfg.setSystemName(app.getSystemName());
        cfg.setClientId(app.getClientId());
        cfg.setClientSecret(app.getClientSecretHash());
        cfg.setClientSecretHashed(true);
        cfg.setApiKeyId(app.getApiKeyId());
        cfg.setStatus(app.getStatus());
        cfg.setTeamId(app.getTeamId());
        cfg.setKbIds(app.getKbIds());
        cfg.setJwtSecret(app.getJwtSecretRef()); // ref 由 resolveJwtSecret 解析
        cfg.setExternalIdentities(toExternalIdentities(app));
        return cfg;
    }

    /** 外部身份映射 → ExternalIdentity（含双主体 actor 三字段、autonomous owner 归属）。 */
    private java.util.List<CrossSystemProperties.ExternalIdentity> toExternalIdentities(SysAppEntity app) {
        java.util.List<CrossSystemProperties.ExternalIdentity> out = new ArrayList<>();
        for (SysAppIdentityEntity identity : identityRepository.findActiveByApp(app.getId())) {
            CrossSystemProperties.ExternalIdentity ei = new CrossSystemProperties.ExternalIdentity();
            ei.setExternalUserId(identity.getExternalUserId());
            ei.setScopes(identity.getScopes());
            String actorType = identity.getActorType();
            String actorId = identity.getActorId();
            String delegationMode = identity.getDelegationMode();
            Long effectiveInternalUserId = identity.getInternalUserId();

            // 若映射声明了 agent actor 且为 autonomous，数据权限归属该 actor 显式配置的服务账号
            if (actorId != null && !actorId.isBlank()) {
                var actor = actorRepository.findByActorId(app.getId(), actorType, actorId);
                if (actor != null && "autonomous".equalsIgnoreCase(actor.getDelegationMode())
                        && actor.getOwnerUserId() != null) {
                    effectiveInternalUserId = actor.getOwnerUserId();
                    delegationMode = "autonomous";
                }
            }
            ei.setInternalUserId(effectiveInternalUserId);
            ei.setActorType(actorType == null || actorType.isBlank() ? "human" : actorType);
            ei.setActorId(actorId);
            ei.setDelegationMode(delegationMode == null || delegationMode.isBlank() ? "direct" : delegationMode);
            out.add(ei);
        }
        return out;
    }
}
