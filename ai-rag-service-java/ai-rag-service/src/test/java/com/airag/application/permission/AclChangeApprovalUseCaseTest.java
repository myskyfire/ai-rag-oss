package com.airag.application.permission;

import com.airag.common.exception.BizException;
import com.airag.infrastructure.entity.AclChangeApprovalEntity;
import com.airag.infrastructure.repository.AclChangeApprovalRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * B6：授权变更审批测试。
 */
class AclChangeApprovalUseCaseTest {

    private final AclChangeApprovalRepository repo = mock(AclChangeApprovalRepository.class);
    private final AclRuleUseCase acl = mock(AclRuleUseCase.class);
    private final AclChangeApprovalUseCase useCase = new AclChangeApprovalUseCase(repo, acl);

    @BeforeEach
    void setUp() {
        stubRepository();
    }

    /** 让 insert 分配 id 并让 findById 返回同一对象，模拟真实仓储。 */
    private void stubRepository() {
        doAnswer(inv -> {
            AclChangeApprovalEntity e = inv.getArgument(0);
            e.setId(500L);
            when(repo.findById(500L)).thenReturn(e);
            return null;
        }).when(repo).insert(any(AclChangeApprovalEntity.class));
    }

    private AclChangeApprovalEntity captured() {
        ArgumentCaptor<AclChangeApprovalEntity> c = ArgumentCaptor.forClass(AclChangeApprovalEntity.class);
        verify(repo).insert(c.capture());
        return c.getValue();
    }

    @Test
    void 提交只登记台账不立即写ACL() {
        useCase.submit("create", "kb", 1L, "team", 2L, "allow", "read", null, 100L);

        AclChangeApprovalEntity e = captured();
        assertEquals("pending", e.getStatus());
        assertEquals(100L, e.getRequestedBy());
        assertNotNull(e.getChecksum());
        verifyNoInteractions(acl); // 提交阶段不得真正写 ACL
    }

    @Test
    void 审批通过才真正写ACL() {
        useCase.submit("create", "kb", 1L, "team", 2L, "allow", "read", null, 100L);
        AclChangeApprovalEntity e = captured();

        Map<String, Object> r = useCase.approve(e.getId(), e.getChecksum(), 999L);

        assertEquals("approved", r.get("status"));
        verify(acl).create(eq("kb"), eq(1L), eq("team"), eq(2L), eq("allow"), eq("read"));
        assertEquals(999L, e.getApprovedBy());
    }

    @Test
    void checksum不匹配拒绝审批且不写ACL() {
        useCase.submit("delete", null, null, null, null, null, null, 55L, 100L);
        AclChangeApprovalEntity e = captured();

        assertThrows(BizException.class, () -> useCase.approve(e.getId(), "wrong", 999L));
        verifyNoInteractions(acl);
    }

    @Test
    void 审批通过执行删除规则() {
        useCase.submit("delete", null, null, null, null, null, null, 55L, 100L);
        AclChangeApprovalEntity e = captured();

        useCase.approve(e.getId(), e.getChecksum(), 999L);

        verify(acl).delete(55L);
    }

    @Test
    void 拒绝审批不执行ACL变更() {
        useCase.submit("create", "kb", 1L, "team", 2L, "allow", "read", null, 100L);
        AclChangeApprovalEntity e = captured();

        useCase.reject(e.getId(), 999L);

        assertEquals("rejected", e.getStatus());
        verifyNoInteractions(acl);
    }

    @Test
    void 重复审批被拒() {
        useCase.submit("create", "kb", 1L, "team", 2L, "allow", "read", null, 100L);
        AclChangeApprovalEntity e = captured();
        e.setStatus("approved");

        assertThrows(BizException.class, () -> useCase.approve(e.getId(), e.getChecksum(), 999L));
    }
}
