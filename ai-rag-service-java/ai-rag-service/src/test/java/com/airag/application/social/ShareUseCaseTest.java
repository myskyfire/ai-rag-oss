package com.airag.application.social;

import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.ShareEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.ShareRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ShareUseCaseTest {

    private ShareRepository repository;
    private KnowledgeItemRepository itemRepository;
    private ShareUseCase useCase;
    private MockedStatic<PermissionHelper> permission;

    @BeforeEach
    void setUp() {
        repository = mock(ShareRepository.class);
        itemRepository = mock(KnowledgeItemRepository.class);
        useCase = new ShareUseCase(repository, itemRepository);
        permission = mockStatic(PermissionHelper.class);
        permission.when(PermissionHelper::getCurrentUserId).thenReturn(42L);
        permission.when(PermissionHelper::isAdmin).thenReturn(false);
    }

    @AfterEach
    void tearDown() {
        permission.close();
    }

    private KnowledgeItemEntity ownItem() {
        KnowledgeItemEntity e = new KnowledgeItemEntity();
        e.setId(1L);
        e.setKbId(7L);
        e.setOwnerId(42L);
        return e;
    }

    @Test
    @DisplayName("默认关闭时创建/读取均拒绝")
    void disabledRejects() {
        ReflectionTestUtils.setField(useCase, "enabled", false);
        assertThrows(RuntimeException.class, () -> useCase.create(1L, null));
        assertThrows(RuntimeException.class, () -> useCase.resolve("token"));
    }

    @Test
    @DisplayName("开启后：owner 可创建随机 token 外链，默认 ttl 生效")
    void ownerCreatesShare() {
        ReflectionTestUtils.setField(useCase, "enabled", true);
        ReflectionTestUtils.setField(useCase, "ttlHours", 72);
        when(itemRepository.findById(1L)).thenReturn(ownItem());
        ShareEntity created = useCase.create(1L, null);
        assertNotNull(created.getShareToken());
        assertTrue(created.getShareToken().matches("[0-9a-f]{32}"));
        assertEquals("read", created.getPermission());
        assertNotNull(created.getExpiresAt());
        verify(repository).save(any());
    }

    @Test
    @DisplayName("开启后：已撤销的 token 读取被拒绝")
    void revokedTokenRejected() {
        ReflectionTestUtils.setField(useCase, "enabled", true);
        ShareEntity share = new ShareEntity();
        share.setShareToken("t1");
        share.setItemId(1L);
        share.setRevoked(true);
        when(repository.findByToken("t1")).thenReturn(share);
        assertThrows(RuntimeException.class, () -> useCase.resolve("t1"));
    }

    @Test
    @DisplayName("开启后：过期 token 读取被拒绝")
    void expiredTokenRejected() {
        ReflectionTestUtils.setField(useCase, "enabled", true);
        ShareEntity share = new ShareEntity();
        share.setShareToken("t2");
        share.setItemId(1L);
        share.setRevoked(false);
        share.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        when(repository.findByToken("t2")).thenReturn(share);
        assertThrows(RuntimeException.class, () -> useCase.resolve("t2"));
    }

    @Test
    @DisplayName("开启后：有效 token 返回条目")
    void validTokenResolves() {
        ReflectionTestUtils.setField(useCase, "enabled", true);
        ShareEntity share = new ShareEntity();
        share.setShareToken("t3");
        share.setItemId(1L);
        share.setRevoked(false);
        share.setExpiresAt(LocalDateTime.now().plusHours(1));
        when(repository.findByToken("t3")).thenReturn(share);
        when(itemRepository.findById(1L)).thenReturn(ownItem());
        KnowledgeItemEntity item = useCase.resolve("t3");
        assertEquals(1L, item.getId());
    }
}
