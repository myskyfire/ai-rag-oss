package com.airag.domain.identity.service;

import cn.hutool.json.JSONUtil;
import com.airag.domain.identity.dto.OrgUserSyncCommand;
import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * A2/A4：组织用户同步幂等测试。
 */
class OrgUserSyncUseCaseTest {

    private final UserRepository repo = mock(UserRepository.class);
    private final OrgUserSyncUseCase useCase = new OrgUserSyncUseCase(repo);

    private OrgUserSyncCommand cmd() {
        OrgUserSyncCommand c = new OrgUserSyncCommand();
        c.setUserCode("EMP001");
        c.setDisplayName("张三");
        c.setEmail("zhangsan@example.com");
        c.setDepartment("研发部");
        c.setJobLevel("P6");
        c.setSource("sid");
        return c;
    }

    @Test
    void 新用户创建且无本地密码() {
        when(repo.findByUserCode("EMP001")).thenReturn(null);
        when(repo.insert(any(UserEntity.class))).thenAnswer(inv -> {
            UserEntity e = inv.getArgument(0);
            e.setId(100L);
            return e;
        });

        OrgUserSyncUseCase.SyncResult r = useCase.sync(cmd());

        assertTrue(r.created());
        assertEquals(100L, r.userId());
        ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
        verify(repo).insert(captor.capture());
        UserEntity saved = captor.getValue();
        assertEquals("EMP001", saved.getUserCode());
        assertEquals("研发部", JSONUtil.parseObj(saved.getExtAttrs()).getStr("department"));
        assertEquals("P6", JSONUtil.parseObj(saved.getExtAttrs()).getStr("jobLevel"));
        assertNull(saved.getPasswordHash(), "外部账号不应有本地密码");
        assertEquals("active", saved.getStatus());
    }

    @Test
    void 已存在用户幂等更新且不覆盖密码与状态() {
        UserEntity existing = new UserEntity();
        existing.setId(200L);
        existing.setUserCode("EMP001");
        existing.setUserName("old");
        existing.setPasswordHash("pbkdf2$old");
        existing.setStatus("inactive");
        existing.setIsPlatformAdmin(1);
        when(repo.findByUserCode("EMP001")).thenReturn(existing);

        OrgUserSyncUseCase.SyncResult r = useCase.sync(cmd());

        assertFalse(r.created());
        assertEquals(200L, r.userId());
        assertEquals("pbkdf2$old", existing.getPasswordHash(), "不得覆盖本地密码");
        assertEquals("inactive", existing.getStatus(), "不得覆盖账号状态");
        assertEquals(1, existing.getIsPlatformAdmin(), "不得提权/降权");
        assertEquals("张三", existing.getDisplayName());
        verify(repo).updateById(existing);
        verify(repo, never()).insert(any());
    }

    @Test
    void extAttrs合并不覆盖已有其它键() {
        UserEntity existing = new UserEntity();
        existing.setId(200L);
        existing.setUserCode("EMP001");
        existing.setExtAttrs("{\"customKey\":\"keep\",\"department\":\"旧部门\"}");
        when(repo.findByUserCode("EMP001")).thenReturn(existing);

        useCase.sync(cmd());

        cn.hutool.json.JSONObject ext = JSONUtil.parseObj(existing.getExtAttrs());
        assertEquals("keep", ext.getStr("customKey"), "保留外部自定义键");
        assertEquals("研发部", ext.getStr("department"), "部门以新值为准");
    }

    @Test
    void 缺省userCode拒绝() {
        OrgUserSyncCommand bad = new OrgUserSyncCommand();
        assertThrows(com.airag.common.exception.BizException.class, () -> useCase.sync(bad));
        verifyNoInteractions(repo);
    }
}
