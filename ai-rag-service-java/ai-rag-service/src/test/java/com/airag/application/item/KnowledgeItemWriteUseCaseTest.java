package com.airag.application.item;

import com.airag.application.review.LifecycleReviewUseCase;
import com.airag.common.exception.BizException;
import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.domain.review.LifecycleReviewService.TransitionResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class KnowledgeItemWriteUseCaseTest {

    private KnowledgeItemDomainService domainService;
    private LifecycleReviewUseCase reviewUseCase;
    private KnowledgeItemWriteUseCase useCase;

    @BeforeEach
    void setUp() {
        domainService = mock(KnowledgeItemDomainService.class);
        reviewUseCase = mock(LifecycleReviewUseCase.class);
        useCase = new KnowledgeItemWriteUseCase(domainService);
        useCase.setLifecycleReviewUseCase(reviewUseCase);
    }

    @Test
    @DisplayName("删除审批拒绝时显式抛出业务异常，杜绝静默 200")
    void deleteItemThrowsWhenReviewRejects() {
        when(reviewUseCase.requestDelete(100L))
                .thenReturn(TransitionResult.fail("当前状态(评审中)不允许执行 REQUEST_DELETE"));

        BizException ex = assertThrows(BizException.class, () -> useCase.deleteItem(100L));
        assertTrue(ex.getMessage().contains("不允许执行"));
        verify(domainService, never()).deleteItem(anyLong());
    }

    @Test
    @DisplayName("删除审批通过时正常返回，不再重复调用物理删除")
    void deleteItemSucceedsWhenReviewAccepts() {
        when(reviewUseCase.requestDelete(100L))
                .thenReturn(new TransitionResult(true, "published", "pending_delete", null));

        assertDoesNotThrow(() -> useCase.deleteItem(100L));
        verify(domainService, never()).deleteItem(anyLong());
    }
}
