package com.airag.application.app;

import com.airag.framework.auth.config.CrossSystemProperties;
import com.airag.infrastructure.entity.SysAppActorEntity;
import com.airag.infrastructure.entity.SysAppEntity;
import com.airag.infrastructure.entity.SysAppIdentityEntity;
import com.airag.infrastructure.repository.SysAppActorRepository;
import com.airag.infrastructure.repository.SysAppIdentityRepository;
import com.airag.infrastructure.repository.SysAppRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 存量跨系统 properties 配置 → 接入应用三表的迁移任务（方案 §7.1）。
 *
 * <p><b>默认关闭</b>：需显式配置 {@code rag.app-registry.migrate-on-startup=true} 才执行。
 * 幂等：按 systemId 判断，已存在则跳过，不覆盖页面上的人工修改。clientSecret / jwtSecret
 * 不明文入库——clientSecret 做 SHA-256 哈希，jwtSecret 只保留引用占位（需人工接密钥环）。</p>
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class AppRegistryMigrationRunner implements ApplicationRunner {

    private static final Logger LOGGER = LoggerFactory.getLogger(AppRegistryMigrationRunner.class);

    private final CrossSystemProperties properties;
    private final SysAppRepository appRepository;
    private final SysAppIdentityRepository identityRepository;
    private final SysAppActorRepository actorRepository;

    @Value("${rag.app-registry.migrate-on-startup:false}")
    private boolean enabled;

    public AppRegistryMigrationRunner(CrossSystemProperties properties,
                                      SysAppRepository appRepository,
                                      SysAppIdentityRepository identityRepository,
                                      SysAppActorRepository actorRepository) {
        this.properties = properties;
        this.appRepository = appRepository;
        this.identityRepository = identityRepository;
        this.actorRepository = actorRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            return;
        }
        int created = 0, skipped = 0, identities = 0;
        for (CrossSystemProperties.SystemConfig sys : properties.getSystems()) {
            if (sys == null || sys.getSystemId() == null || sys.getSystemId().isBlank()) {
                continue;
            }
            if (appRepository.findBySystemId(sys.getSystemId()) != null) {
                skipped++;
                continue;
            }
            try {
                SysAppEntity app = new SysAppEntity();
                app.setSystemId(sys.getSystemId());
                app.setSystemName(sys.getSystemName() == null ? sys.getSystemId() : sys.getSystemName());
                app.setStatus("active");
                app.setClientId(sys.getClientId());
                app.setClientSecretHash(sys.getClientSecret() == null
                        ? null : SysAppRepository.sha256Hex(sys.getClientSecret()));
                app.setApiKeyId(sys.getApiKeyId());
                // 存量 properties 无 teamId：迁移到团队 0（个人/默认团队），管理员可在页面上改绑
                app.setTeamId(0L);
                app.setDescription("由存量 properties 配置迁移");
                appRepository.insert(app);
                created++;

                for (CrossSystemProperties.ExternalIdentity ei : sys.getExternalIdentities()) {
                    if (ei == null || ei.getExternalUserId() == null || ei.getInternalUserId() == null) {
                        continue;
                    }
                    SysAppIdentityEntity identity = new SysAppIdentityEntity();
                    identity.setAppId(app.getId());
                    identity.setExternalUserId(ei.getExternalUserId());
                    identity.setInternalUserId(ei.getInternalUserId());
                    identity.setScopes(ei.getScopes());
                    identity.setActorType(ei.getActorType());
                    identity.setActorId(ei.getActorId());
                    identity.setDelegationMode(ei.getDelegationMode());
                    identityRepository.insert(identity);
                    identities++;
                }
                // 存量配置里出现的 agent actor，登记为行为主体（平台权威声明）
                for (CrossSystemProperties.ExternalIdentity ei : sys.getExternalIdentities()) {
                    if (ei == null || ei.getActorId() == null || "human".equals(ei.getActorType())) {
                        continue;
                    }
                    SysAppActorEntity actor = new SysAppActorEntity();
                    actor.setAppId(app.getId());
                    actor.setActorType(ei.getActorType());
                    actor.setActorId(ei.getActorId());
                    actor.setDelegationMode(ei.getDelegationMode());
                    actor.setDisplayName("迁移-" + ei.getActorId());
                    try {
                        actorRepository.insert(actor);
                    } catch (Exception ignore) {
                        // 同一 actorId 被多个 identity 引用时唯一键冲突，忽略重复
                    }
                }
            } catch (Exception e) {
                LOGGER.error("【接入应用迁移】迁移失败 | systemId={}", sys.getSystemId(), e);
            }
        }
        LOGGER.info("【接入应用迁移】完成 | 新建={} | 跳过={} | 映射={} | 开关={}",
                created, skipped, identities, enabled);
    }
}
