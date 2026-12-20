package com.airag.infrastructure.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import com.airag.application.storage.TeamStorageBackendService;
import com.airag.application.storage.TeamStorageBackendService.ResolvedBackend;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.gateway.config.ObjectStorageProperties;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import java.lang.reflect.Method;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 团队级 S3 存储路由测试：验证 objectKey → kbId → teamId → 后端 的解析与回落。
 */
@ExtendWith(MockitoExtension.class)
class TeamStorageRoutingTest {

    private static final Long KB_ID = 111L;
    private static final Long TEAM_ID = 222L;

    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Mock
    private TeamStorageBackendService teamStorageBackendService;

    private ObjectStorageProperties properties;
    private S3ObjectStorage storage;
    private Method parseKbId;
    private Method resolveTarget;

    @BeforeEach
    void setUp() throws Exception {
        properties = new ObjectStorageProperties();
        storage = new S3ObjectStorage(properties, knowledgeBaseRepository, teamStorageBackendService);
        parseKbId = S3ObjectStorage.class.getDeclaredMethod("parseKbId", String.class);
        parseKbId.setAccessible(true);
        resolveTarget = S3ObjectStorage.class.getDeclaredMethod("resolveTarget", String.class);
        resolveTarget.setAccessible(true);
    }

    @Test
    void parseKbIdOnlyAcceptsRawPrefix() throws Exception {
        assertEquals(KB_ID, parseKbId.invoke(storage, "raw/111/hash_file.pdf"));
        assertNull(parseKbId.invoke(storage, "audit-export/2026-12-20/audit.json"));
        assertNull(parseKbId.invoke(storage, "raw/notanumber/x.pdf"));
        assertNull(parseKbId.invoke(storage, "raw/111"));
    }

    @Test
    void nonRawKeyFallsBackToDefaultBackend() throws Exception {
        Object target = resolveTarget.invoke(storage, "audit-export/2026-12-20/audit.json");
        assertTrue(isDefault(target));
        assertEquals("audit-export/2026-12-20/audit.json", objectKeyOf(target));
    }

    @Test
    void teamWithBackendRoutesToTeamBackend() throws Exception {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(KB_ID);
        kb.setTeamId(TEAM_ID);
        when(knowledgeBaseRepository.findById(KB_ID)).thenReturn(kb);
        when(teamStorageBackendService.resolveForRouting(TEAM_ID)).thenReturn(teamBackend());

        Object target = resolveTarget.invoke(storage, "raw/111/hash_file.pdf");
        assertTrue(!isDefault(target));
        assertEquals("team-bucket", bucketOf(target));
        assertEquals("prefix/raw/111/hash_file.pdf", objectKeyOf(target));
    }

    @Test
    void teamWithoutBackendFallsBackToDefault() throws Exception {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(KB_ID);
        kb.setTeamId(TEAM_ID);
        when(knowledgeBaseRepository.findById(KB_ID)).thenReturn(kb);
        when(teamStorageBackendService.resolveForRouting(TEAM_ID)).thenReturn(null);

        Object target = resolveTarget.invoke(storage, "raw/111/hash_file.pdf");
        assertTrue(isDefault(target));
        assertEquals("ai-rag", bucketOf(target));
        assertEquals("raw/111/hash_file.pdf", objectKeyOf(target));
    }

    @Test
    void missingKbFallsBackToDefault() throws Exception {
        when(knowledgeBaseRepository.findById(KB_ID)).thenReturn(null);
        Object target = resolveTarget.invoke(storage, "raw/111/hash_file.pdf");
        assertTrue(isDefault(target));
    }

    private ResolvedBackend teamBackend() {
        ResolvedBackend b = new ResolvedBackend();
        b.setTeamId(TEAM_ID);
        b.setEndpoint("http://team-s3:9000");
        b.setAccessKey("ak");
        b.setSecretKey("sk");
        b.setBucket("team-bucket");
        b.setPathPrefix("prefix");
        return b;
    }

    private boolean isDefault(Object target) throws Exception {
        java.lang.reflect.Field f = target.getClass().getDeclaredField("isDefault");
        f.setAccessible(true);
        return (Boolean) f.get(target);
    }

    private String bucketOf(Object target) throws Exception {
        java.lang.reflect.Field f = target.getClass().getDeclaredField("bucket");
        f.setAccessible(true);
        return (String) f.get(target);
    }

    private String objectKeyOf(Object target) throws Exception {
        java.lang.reflect.Field f = target.getClass().getDeclaredField("objectKey");
        f.setAccessible(true);
        return (String) f.get(target);
    }
}
