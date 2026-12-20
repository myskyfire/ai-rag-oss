package com.airag.application.datasource;

import com.airag.infrastructure.entity.ExternalIdentityMapEntity;
import com.airag.infrastructure.repository.ExternalIdentityMapRepository;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 外部身份映射核对用例（P3）。
 *
 * <p>连接器拿到源端用户/组后，可按邮箱/手机号自动匹配平台账号并标记待复核；
 * 管理员在这里核对并修正 platform_id，未映射项保持 NULL 走 fail-closed。</p>
 *
 * @author Copilot
 * @since 2026-12-18
 */
@Component
public class ExternalIdentityMapUseCase {

    private final ExternalIdentityMapRepository repository;

    public ExternalIdentityMapUseCase(ExternalIdentityMapRepository repository) {
        this.repository = repository;
    }

    public List<ExternalIdentityMapEntity> list(String sourceType, Boolean onlyUnmapped) {
        return repository.listAll(sourceType, onlyUnmapped);
    }

    /** 登记/更新映射。autoMatched 由自动匹配流程置位，人工修正后应清除。 */
    public ExternalIdentityMapEntity save(String sourceType, String identityType, String externalId,
                                          Long platformId, String displayName, Boolean autoMatched) {
        if (sourceType == null || sourceType.isBlank()
                || externalId == null || externalId.isBlank()) {
            throw new IllegalArgumentException("sourceType and externalId are required");
        }
        if (!"user".equals(identityType) && !"group".equals(identityType)) {
            throw new IllegalArgumentException("identityType must be user or group");
        }
        ExternalIdentityMapEntity entity = repository.findOne(sourceType, identityType, externalId);
        if (entity == null) {
            entity = new ExternalIdentityMapEntity();
        }
        entity.setSourceType(sourceType.trim());
        entity.setIdentityType(identityType);
        entity.setExternalId(externalId.trim());
        entity.setPlatformId(platformId);
        entity.setDisplayName(displayName);
        entity.setAutoMatched(Boolean.TRUE.equals(autoMatched));
        repository.save(entity);
        return entity;
    }

    public void delete(Long id) {
        repository.deleteById(id);
    }
}
