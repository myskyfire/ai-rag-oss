package com.airag.application.task;

import com.airag.common.auth.CurrentIdentityProvider;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.task.vo.DocumentProgressVO;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.TaskRepository;
import com.airag.infrastructure.repository.TaskStageRepository;
import com.airag.infrastructure.repository.TeamRepository;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 文档进度查询的知识库白名单与归属校验回归测试。
 */
class DocumentProgressUseCaseScopeTest {

    private KnowledgeItemRepository knowledgeItemRepository;
    private TaskRepository taskRepository;
    private TaskStageRepository taskStageRepository;
    private TeamRepository teamRepository;
    private CurrentIdentityProvider identityProvider;
    private DocumentProgressUseCase useCase;

    @BeforeEach
    void setUp() {
        knowledgeItemRepository = mock(KnowledgeItemRepository.class);
        taskRepository = mock(TaskRepository.class);
        taskStageRepository = mock(TaskStageRepository.class);
        teamRepository = mock(TeamRepository.class);
        identityProvider = mock(CurrentIdentityProvider.class);
        useCase = new DocumentProgressUseCase(taskRepository, taskStageRepository,
                knowledgeItemRepository, teamRepository, identityProvider);
        when(knowledgeItemRepository.findById(42L)).thenReturn(item());
        when(identityProvider.getCurrentUserId()).thenReturn(7L);
    }

    @Test
    @DisplayName("归属与白名单均通过时返回文档进度")
    void shouldAllowWhenOwnerAndKbInScope() {
        DocumentProgressVO vo = useCase.getByItem(42L, Set.of(101L, 102L));
        assertEquals(42L, vo.getItemId());
        assertEquals("pending", vo.getTaskStatus());
    }

    @Test
    @DisplayName("知识库不在白名单内时拒绝，且不读取任务表")
    void shouldDenyWhenKbOutsideScope() {
        BizException ex = assertThrows(BizException.class,
                () -> useCase.getByItem(42L, Set.of(202L)));
        assertEquals(ErrorCodes.FORBIDDEN, ex.getCode());
        verifyNoInteractions(taskRepository, taskStageRepository, teamRepository);
    }

    @Test
    @DisplayName("空集白名单视为全部拒绝")
    void shouldDenyAllWhenScopeEmpty() {
        BizException ex = assertThrows(BizException.class,
                () -> useCase.getByItem(42L, Set.of()));
        assertEquals(ErrorCodes.FORBIDDEN, ex.getCode());
        verifyNoInteractions(taskRepository, taskStageRepository, teamRepository);
    }

    @Test
    @DisplayName("白名单通过但非创建人/所有者/团队成员时仍按归属拒绝")
    void shouldStillDenyWhenNotOwner() {
        when(identityProvider.getCurrentUserId()).thenReturn(8L);
        when(teamRepository.isActiveMember(null, 8L)).thenReturn(false);

        BizException ex = assertThrows(BizException.class,
                () -> useCase.getByItem(42L, Set.of(101L)));
        assertEquals(ErrorCodes.FORBIDDEN, ex.getCode());
        verifyNoInteractions(taskRepository, taskStageRepository);
    }

    private KnowledgeItemEntity item() {
        KnowledgeItemEntity item = new KnowledgeItemEntity();
        item.setId(42L);
        item.setKbId(101L);
        item.setCreatedBy(7L);
        item.setOwnerId(7L);
        item.setTitle("测试文档");
        return item;
    }
}
