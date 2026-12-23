package com.airag.application.review;

import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.AnswerReviewEntity;
import com.airag.infrastructure.repository.AnswerReviewRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AnswerReviewUseCaseTest {

    private AnswerReviewRepository repository;
    private AnswerReviewUseCase useCase;
    private MockedStatic<PermissionHelper> permission;

    @BeforeEach
    void setUp() {
        repository = mock(AnswerReviewRepository.class);
        useCase = new AnswerReviewUseCase(repository);
        permission = mockStatic(PermissionHelper.class);
        permission.when(PermissionHelper::getCurrentUserId).thenReturn(9L);
        permission.when(PermissionHelper::isTeamAdmin).thenReturn(true);
    }

    @AfterEach
    void tearDown() { permission.close(); }

    @Test
    @DisplayName("默认关闭：submit 返回 null，不入队")
    void disabledNoop() {
        ReflectionTestUtils.setField(useCase, "enabled", false);
        assertNull(useCase.submit(1L, "t", 2L, 3L, "问题", "答案"));
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("开启后：答案入队并带 pending 状态")
    void enabledSubmits() {
        ReflectionTestUtils.setField(useCase, "enabled", true);
        when(repository.save(any())).thenAnswer(inv -> {
            AnswerReviewEntity e = inv.getArgument(0);
            e.setId(100L);
            return e;
        });
        AnswerReviewEntity r = useCase.submit(1L, "t", 2L, 3L, "问题", "答案");
        assertNotNull(r);
        assertEquals(100L, r.getId());
        verify(repository).save(argThat(e -> "答案".equals(e.getAnswer()) && "问题".equals(e.getQuestion())));
    }

    @Test
    @DisplayName("审核：管理员可 approve/reject；记录不存在时拒绝")
    void reviewFlow() {
        ReflectionTestUtils.setField(useCase, "enabled", true);
        AnswerReviewEntity entity = new AnswerReviewEntity();
        entity.setId(100L);
        when(repository.findById(100L)).thenReturn(entity);
        assertDoesNotThrow(() -> useCase.review(100L, true, "通过"));
        verify(repository).review(100L, "approved", 9L, "通过");
        assertThrows(RuntimeException.class, () -> useCase.review(999L, false, "x"));
    }

    @Test
    @DisplayName("非管理员不能审核")
    void nonAdminRejected() {
        ReflectionTestUtils.setField(useCase, "enabled", true);
        permission.when(PermissionHelper::isTeamAdmin).thenReturn(false);
        assertThrows(RuntimeException.class, () -> useCase.review(100L, true, null));
    }

    @Test
    @DisplayName("团队管理员（owner/admin）可审核，即使非全局 admin")
    void teamAdminCanReview() {
        ReflectionTestUtils.setField(useCase, "enabled", true);
        permission.when(PermissionHelper::isTeamAdmin).thenReturn(true);
        AnswerReviewEntity entity = new AnswerReviewEntity();
        entity.setId(101L);
        when(repository.findById(101L)).thenReturn(entity);
        assertDoesNotThrow(() -> useCase.review(101L, true, "通过"));
        verify(repository).review(101L, "approved", 9L, "通过");
    }
}
