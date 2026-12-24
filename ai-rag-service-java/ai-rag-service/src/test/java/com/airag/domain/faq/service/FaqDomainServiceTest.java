package com.airag.domain.faq.service;

import com.airag.domain.faq.dto.CreateFaqCommand;
import com.airag.domain.faq.dto.UpdateFaqCommand;
import com.airag.domain.faq.vo.FaqDetailVO;
import com.airag.infrastructure.entity.FaqEntity;
import com.airag.infrastructure.repository.FaqRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FaqDomainServiceTest {

    @Mock
    private FaqRepository faqRepository;

    @Test
    void 应创建启用且未删除的FAQ并映射全部业务字段() {
        CreateFaqCommand command = 创建命令();
        when(faqRepository.save(org.mockito.ArgumentMatchers.any(FaqEntity.class))).thenAnswer(invocation -> {
            FaqEntity entity = invocation.getArgument(0);
            entity.setId(81L);
            return entity;
        });

        FaqDetailVO result = 服务().create(command);

        ArgumentCaptor<FaqEntity> captor = ArgumentCaptor.forClass(FaqEntity.class);
        verify(faqRepository).save(captor.capture());
        FaqEntity saved = captor.getValue();
        assertEquals(9L, saved.getKbId());
        assertEquals(12L, saved.getItemId());
        assertEquals("积分规则如何计算？", saved.getQuestion());
        assertEquals("按订单金额与规则计算积分。", saved.getAnswer());
        assertEquals("确认订单 → 计算规则 → 发放积分", saved.getAnswerSteps());
        assertEquals("积分", saved.getFaqCategory());
        assertEquals("会员", saved.getProductLine());
        assertEquals("manual", saved.getSourceType());
        assertEquals("https://example.invalid/points", saved.getSourceUrl());
        assertEquals("team", saved.getVisibilityScope());
        assertEquals("active", saved.getStatus());
        assertEquals(0, saved.getIsDeleted());
        assertEquals(1001L, saved.getCreatedBy());
        assertEquals(7L, saved.getTeamId());
        assertEquals(1001L, saved.getOwnerId());
        assertEquals(81L, result.getId());
        assertEquals("积分规则如何计算？", result.getQuestion());
        assertEquals("active", result.getStatus());
    }

    @Test
    void 问题或答案为空白时不得写入FAQ() {
        CreateFaqCommand questionBlank = 创建命令();
        questionBlank.setQuestion("  ");
        CreateFaqCommand answerBlank = 创建命令();
        answerBlank.setAnswer("\t");

        assertThrows(IllegalArgumentException.class, () -> 服务().create(questionBlank));
        assertThrows(IllegalArgumentException.class, () -> 服务().create(answerBlank));

        verify(faqRepository, never()).save(org.mockito.ArgumentMatchers.any(FaqEntity.class));
    }

    @Test
    void 应覆盖更新命令中的FAQ字段并保留未参与更新的来源字段() {
        FaqEntity existing = FAQ(88L);
        when(faqRepository.findById(88L)).thenReturn(existing);
        when(faqRepository.update(existing)).thenReturn(existing);
        UpdateFaqCommand command = new UpdateFaqCommand();
        command.setFaqId(88L);
        command.setQuestion("新版积分规则如何计算？");
        command.setAnswer("新版答案");
        command.setAnswerSteps("新版步骤");
        command.setFaqCategory("新分类");
        command.setProductLine("新产品线");
        command.setVisibilityScope("private");

        FaqDetailVO result = 服务().update(command);

        verify(faqRepository).update(existing);
        assertEquals("新版积分规则如何计算？", existing.getQuestion());
        assertEquals("新版答案", existing.getAnswer());
        assertEquals("新版步骤", existing.getAnswerSteps());
        assertEquals("新分类", existing.getFaqCategory());
        assertEquals("新产品线", existing.getProductLine());
        assertEquals("private", existing.getVisibilityScope());
        assertEquals("manual", existing.getSourceType());
        assertEquals("https://example.invalid/points", existing.getSourceUrl());
        assertEquals("新版答案", result.getAnswer());
    }

    @Test
    void 应委托软删除并映射列表查询参数与结果() {
        FaqEntity first = FAQ(1L);
        FaqEntity second = FAQ(2L);
        when(faqRepository.listByKbId(9L, "会员", "积分")).thenReturn(List.of(first, second));

        List<FaqDetailVO> result = 服务().list(9L, "会员", "积分");
        服务().delete(2L);

        assertEquals(2, result.size());
        assertEquals(1L, result.get(0).getId());
        assertEquals("积分规则如何计算？", result.get(1).getQuestion());
        verify(faqRepository).softDelete(2L);
    }

    private FaqDomainService 服务() {
        return new FaqDomainService(faqRepository);
    }

    private CreateFaqCommand 创建命令() {
        CreateFaqCommand command = new CreateFaqCommand();
        command.setKbId(9L);
        command.setItemId(12L);
        command.setQuestion("积分规则如何计算？");
        command.setAnswer("按订单金额与规则计算积分。");
        command.setAnswerSteps("确认订单 → 计算规则 → 发放积分");
        command.setFaqCategory("积分");
        command.setProductLine("会员");
        command.setSourceType("manual");
        command.setSourceUrl("https://example.invalid/points");
        command.setVisibilityScope("team");
        command.setCreatedBy(1001L);
        command.setTeamId(7L);
        return command;
    }

    private FaqEntity FAQ(Long id) {
        FaqEntity entity = new FaqEntity();
        entity.setId(id);
        entity.setKbId(9L);
        entity.setItemId(12L);
        entity.setQuestion("积分规则如何计算？");
        entity.setAnswer("按订单金额与规则计算积分。");
        entity.setAnswerSteps("确认订单 → 计算规则 → 发放积分");
        entity.setFaqCategory("积分");
        entity.setProductLine("会员");
        entity.setSourceType("manual");
        entity.setSourceUrl("https://example.invalid/points");
        entity.setVisibilityScope("team");
        entity.setStatus("active");
        entity.setIsDeleted(0);
        return entity;
    }
}
