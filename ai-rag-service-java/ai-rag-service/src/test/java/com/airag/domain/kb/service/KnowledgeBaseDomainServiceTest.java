package com.airag.domain.kb.service;

import com.airag.common.exception.BizException;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.domain.kb.dto.CreateKnowledgeBaseCommand;
import com.airag.domain.kb.dto.UpdateKnowledgeBaseCommand;
import com.airag.domain.kb.vo.KbConfigVO;
import com.airag.domain.permission.service.AclVersionService;
import com.airag.domain.team.service.TeamDomainService;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.ModelEntity;
import com.airag.infrastructure.repository.FaqRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.ModelRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KnowledgeBaseDomainServiceTest {

    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;
    @Mock
    private KnowledgeItemRepository knowledgeItemRepository;
    @Mock
    private FaqRepository faqRepository;
    @Mock
    private KnowledgeItemDomainService knowledgeItemDomainService;
    @Mock
    private UnifiedIdentityProvider unifiedIdentityProvider;
    @Mock
    private AclVersionService aclVersionService;
    @Mock
    private TeamDomainService teamDomainService;
    @Mock
    private ModelRepository modelRepository;

    @Test
    void 应创建带默认团队可见性和普通敏感度的知识库() {
        CreateKnowledgeBaseCommand command = 创建命令();
        when(knowledgeBaseRepository.existsByCode("points-kb")).thenReturn(false);
        when(unifiedIdentityProvider.getCurrentUserId()).thenReturn(null);
        ModelEntity embedding = new ModelEntity();
        embedding.setModelCode("qwen3.7-text-embedding-flash");
        embedding.setDefaultDimension(1024);
        when(modelRepository.findDefaultByType("embedding")).thenReturn(embedding);
        when(knowledgeBaseRepository.save(any(KnowledgeBaseEntity.class))).thenAnswer(invocation -> {
            KnowledgeBaseEntity entity = invocation.getArgument(0);
            entity.setId(66L);
            return entity;
        });

        服务().create(command);

        ArgumentCaptor<KnowledgeBaseEntity> captor = ArgumentCaptor.forClass(KnowledgeBaseEntity.class);
        verify(knowledgeBaseRepository).save(captor.capture());
        KnowledgeBaseEntity saved = captor.getValue();
        assertEquals("points-kb", saved.getKbCode());
        assertEquals("积分规则知识库", saved.getKbName());
        assertEquals("team", saved.getKbType());
        assertEquals("team", saved.getVisibilityScope());
        assertEquals("active", saved.getStatus());
        assertEquals("normal", saved.getSensitivityLevel());
        assertNull(saved.getParentId());
        assertEquals("{\"embeddingModel\":\"qwen3.7-text-embedding-flash\",\"embeddingDimension\":1024}", saved.getExtAttrs());
        verify(knowledgeBaseRepository, never()).addMember(anyLong(), anyLong(), any());
    }

    @Test
    void 知识库编码重复时不得保存或添加成员() {
        when(knowledgeBaseRepository.existsByCode("points-kb")).thenReturn(true);

        assertThrows(BizException.class, () -> 服务().create(创建命令()));

        verify(knowledgeBaseRepository, never()).save(any(KnowledgeBaseEntity.class));
        verify(knowledgeBaseRepository, never()).addMember(anyLong(), anyLong(), any());
    }

    @Test
    void 更新应把命令字段原样传给元数据仓储() {
        UpdateKnowledgeBaseCommand command = new UpdateKnowledgeBaseCommand();
        command.setKbName("新版积分规则知识库");
        command.setDescription("新版说明");
        command.setVisibilityScope("private");
        command.setStatus("inactive");
        command.setSensitivityLevel("sensitive");
        KnowledgeBaseEntity updated = 知识库(66L);
        updated.setKbName(command.getKbName());
        when(knowledgeBaseRepository.existsById(66L)).thenReturn(true);
        when(knowledgeBaseRepository.findById(66L)).thenReturn(updated);

        服务().update(66L, command);

        verify(knowledgeBaseRepository).updateMeta(66L, "新版积分规则知识库", "新版说明",
                "private", "inactive", "sensitive");
    }

    @Test
    void 存在文档或知识库不存在时不得删除知识库() {
        when(knowledgeBaseRepository.existsById(66L)).thenReturn(true);
        when(knowledgeItemRepository.countByKbId(66L)).thenReturn(2);
        when(knowledgeBaseRepository.existsById(404L)).thenReturn(false);

        assertThrows(BizException.class, () -> 服务().delete(66L));
        assertThrows(BizException.class, () -> 服务().delete(404L));

        verify(knowledgeBaseRepository, never()).softDelete(anyLong());
    }

    @Test
    void 空知识库应委托仓储执行软删除() {
        when(knowledgeBaseRepository.existsById(66L)).thenReturn(true);
        when(knowledgeItemRepository.countByKbId(66L)).thenReturn(0);

        服务().delete(66L);

        verify(knowledgeBaseRepository).softDelete(66L);
    }

    @Test
    void FAQ阈值未配置时默认为9() {
        when(knowledgeBaseRepository.existsById(66L)).thenReturn(true);
        when(knowledgeBaseRepository.getConfigSnapshot(66L)).thenReturn("{\"llmModel\":\"m\"}");
        assertEquals(9.0, 服务().getConfig(66L).getFaqPriorityThreshold());
    }

    @Test
    void FAQ阈值按配置读取并钳制到范围() {
        when(knowledgeBaseRepository.existsById(66L)).thenReturn(true);
        when(knowledgeBaseRepository.getConfigSnapshot(66L))
            .thenReturn("{\"faqPriorityThreshold\":7.5}");
        assertEquals(7.5, 服务().getConfig(66L).getFaqPriorityThreshold());

        when(knowledgeBaseRepository.getConfigSnapshot(66L))
            .thenReturn("{\"faqPriorityThreshold\":99}");
        assertEquals(10.0, 服务().getConfig(66L).getFaqPriorityThreshold());

        when(knowledgeBaseRepository.getConfigSnapshot(66L))
            .thenReturn("{\"faqPriorityThreshold\":1}");
        assertEquals(6.0, 服务().getConfig(66L).getFaqPriorityThreshold());
    }

    private KnowledgeBaseDomainService 服务() {
        return new KnowledgeBaseDomainService(knowledgeBaseRepository, knowledgeItemRepository, faqRepository,
                knowledgeItemDomainService, unifiedIdentityProvider, aclVersionService, teamDomainService, modelRepository);
    }

    private CreateKnowledgeBaseCommand 创建命令() {
        CreateKnowledgeBaseCommand command = new CreateKnowledgeBaseCommand();
        command.setKbCode("points-kb");
        command.setKbName("积分规则知识库");
        command.setDescription("积分 PRD 规则");
        command.setParentId(0L);
        return command;
    }

    private KnowledgeBaseEntity 知识库(Long id) {
        KnowledgeBaseEntity entity = new KnowledgeBaseEntity();
        entity.setId(id);
        entity.setKbCode("points-kb");
        entity.setKbName("积分规则知识库");
        entity.setKbType("team");
        entity.setVisibilityScope("team");
        entity.setStatus("active");
        entity.setSensitivityLevel("normal");
        entity.setExtAttrs("{}");
        return entity;
    }
}
