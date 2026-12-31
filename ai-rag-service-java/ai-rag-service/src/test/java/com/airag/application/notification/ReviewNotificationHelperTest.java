package com.airag.application.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.airag.domain.enums.MemberRole;
import com.airag.infrastructure.entity.FaqEntity;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.TeamMemberEntity;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.TeamRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

/**
 * 审批通知跳转口径：发给审批人的待审通知进 /review/pending，
 * 发给提交人的结果通知进 /notification/list，不得把提交人引到空的审批工作台。
 */
class ReviewNotificationHelperTest {

    private NotificationService notificationService;
    private TeamRepository teamRepository;
    private KnowledgeBaseRepository knowledgeBaseRepository;
    private ReviewNotificationHelper helper;

    @BeforeEach
    void setUp() {
        notificationService = Mockito.mock(NotificationService.class);
        teamRepository = Mockito.mock(TeamRepository.class);
        knowledgeBaseRepository = Mockito.mock(KnowledgeBaseRepository.class);
        helper = new ReviewNotificationHelper(notificationService, teamRepository, knowledgeBaseRepository);
    }

    @Test
    void itemDecisionToSubmitterLinksToNotificationCenter() {
        KnowledgeItemEntity item = new KnowledgeItemEntity();
        item.setId(101L);
        item.setKbId(10L);
        item.setTitle("测试文档");
        item.setCreatedBy(7L);

        helper.notifyItemDecisionTo(item, true, "通过");
        assertEquals("/notification/list", captureLastMessage().getLink());
        assertEquals(List.of(7L), captureLastMessage().getRecipientIds());

        helper.notifyItemDecisionTo(item, false, "请补充材料");
        assertEquals("/notification/list", captureLastMessage().getLink());
    }

    @Test
    void faqDecisionToSubmitterLinksToNotificationCenter() {
        FaqEntity faq = new FaqEntity();
        faq.setId(202L);
        faq.setQuestion("如何申请权限？");
        faq.setCreatedBy(8L);

        helper.notifyFaqDecision(faq, true, null);
        assertEquals("/notification/list", captureLastMessage().getLink());
        assertEquals(List.of(8L), captureLastMessage().getRecipientIds());

        helper.notifyFaqDecision(faq, false, "表述需调整");
        assertEquals("/notification/list", captureLastMessage().getLink());
    }

    @Test
    void submittedAndDeleteNotificationsStillLinkToPendingWorkbench() {
        KnowledgeItemEntity item = new KnowledgeItemEntity();
        item.setId(101L);
        item.setKbId(10L);
        item.setTeamId(1L);
        item.setTitle("测试文档");
        TeamMemberEntity admin = new TeamMemberEntity();
        admin.setUserId(9L);
        admin.setMemberRole(MemberRole.ADMIN.getCode());
        when(teamRepository.listMembers(1L)).thenReturn(List.of(admin));

        helper.notifyItemSubmitted(item, 7L);
        assertEquals("/review/pending", captureLastMessage().getLink());
        assertEquals(List.of(9L), captureLastMessage().getRecipientIds());

        helper.notifyDeleteRequested(item, 7L);
        assertEquals("/review/pending", captureLastMessage().getLink());

        FaqEntity faq = new FaqEntity();
        faq.setId(202L);
        faq.setQuestion("如何申请权限？");
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setTeamId(1L);
        when(knowledgeBaseRepository.findById(10L)).thenReturn(kb);

        helper.notifyFaqSubmitted(faq, 10L, 7L);
        assertEquals("/review/pending", captureLastMessage().getLink());
    }

    private NotificationMessage captureLastMessage() {
        ArgumentCaptor<NotificationMessage> captor = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(notificationService, Mockito.atLeastOnce()).send(captor.capture());
        return captor.getValue();
    }
}
