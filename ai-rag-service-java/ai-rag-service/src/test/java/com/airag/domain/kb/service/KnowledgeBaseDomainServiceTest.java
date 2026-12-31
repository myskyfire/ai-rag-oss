package com.airag.domain.kb.service;

import com.airag.common.exception.BizException;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.domain.kb.dto.CreateKnowledgeBaseCommand;
import com.airag.domain.kb.dto.UpdateKnowledgeBaseCommand;
import com.airag.domain.kb.vo.KbConfigVO;
import com.airag.domain.permission.service.AclVersionService;
import com.airag.domain.team.service.TeamAuthorizationService;
import com.airag.domain.team.service.TeamDomainService;
import com.airag.infrastructure.repository.UserRepository;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.ModelEntity;
import com.airag.infrastructure.entity.UserEntity;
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
    private TeamAuthorizationService teamAuthorizationService;
    @Mock
    private UserRepository userRepository;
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
        when(unifiedIdentityProvider.getCurrentUserId()).thenReturn(null); // 跨系统调用，无登录身份
        when(knowledgeBaseRepository.findById(66L)).thenReturn(updated);

        服务().update(66L, command);

        verify(knowledgeBaseRepository).updateMeta(66L, "新版积分规则知识库", "新版说明",
                "private", "inactive", "sensitive");
    }

    @Test
    void 存在文档或知识库不存在时不得删除知识库() {
        when(unifiedIdentityProvider.getCurrentUserId()).thenReturn(null); // 跨系统调用
        when(knowledgeBaseRepository.findById(66L)).thenReturn(知识库(66L));
        when(knowledgeItemRepository.countByKbId(66L)).thenReturn(2);
        when(knowledgeBaseRepository.findById(404L)).thenReturn(null);

        assertThrows(BizException.class, () -> 服务().delete(66L));
        assertThrows(BizException.class, () -> 服务().delete(404L));

        verify(knowledgeBaseRepository, never()).softDelete(anyLong());
    }

    @Test
    void 空知识库应委托仓储执行软删除() {
        when(unifiedIdentityProvider.getCurrentUserId()).thenReturn(null); // 跨系统调用
        when(knowledgeBaseRepository.findById(66L)).thenReturn(知识库(66L));
        when(knowledgeItemRepository.countByKbId(66L)).thenReturn(0);

        服务().delete(66L);

        verify(knowledgeBaseRepository).softDelete(66L);
    }

    @Test
    void 别人owner的空间里建库强制为团队库并归当前空间() {
        // 场景：切到别人 owner 的团队 200，即便前端传 personal/团队999，也应强制 team + 归 200
        CreateKnowledgeBaseCommand command = 创建命令();
        command.setKbType("personal");   // 前端误传
        command.setTeamId(999L);         // 前端误传
        登录用户(42L, 200L);
        when(teamDomainService.isOwner(200L, 42L)).thenReturn(false); // 当前空间非本人 owner
        when(teamDomainService.isCurrentUserMember(200L)).thenReturn(true);
        可保存(66L);

        服务().create(command);

        ArgumentCaptor<KnowledgeBaseEntity> captor = ArgumentCaptor.forClass(KnowledgeBaseEntity.class);
        verify(knowledgeBaseRepository).save(captor.capture());
        KnowledgeBaseEntity saved = captor.getValue();
        assertEquals("team", saved.getKbType());   // 强制团队库
        assertEquals(200L, saved.getTeamId());     // 归当前空间，忽略前端 999
        assertEquals(42L, saved.getOwnerId());
    }

    @Test
    void 别人owner的空间非在册成员时建库直接拒绝() {
        CreateKnowledgeBaseCommand command = 创建命令();
        登录用户(42L, 300L);
        when(teamDomainService.isOwner(300L, 42L)).thenReturn(false);
        when(teamDomainService.isCurrentUserMember(300L)).thenReturn(false); // fail-closed

        assertThrows(BizException.class, () -> 服务().create(command));
        verify(knowledgeBaseRepository, never()).save(any(KnowledgeBaseEntity.class));
    }

    @Test
    void 本人空间选个人库时归个人空间锚点() {
        CreateKnowledgeBaseCommand command = new CreateKnowledgeBaseCommand();
        command.setKbCode("mine-kb");
        command.setKbName("我的笔记");
        command.setKbType("personal");
        登录用户(42L, 7L);                            // 当前在本人个人空间
        when(teamDomainService.isOwner(7L, 42L)).thenReturn(true);
        个人空间锚点(42L, 7L);
        可保存(88L);

        服务().create(command);

        ArgumentCaptor<KnowledgeBaseEntity> captor = ArgumentCaptor.forClass(KnowledgeBaseEntity.class);
        verify(knowledgeBaseRepository).save(captor.capture());
        KnowledgeBaseEntity saved = captor.getValue();
        assertEquals("personal", saved.getKbType());
        assertEquals(7L, saved.getTeamId());         // 归个人空间锚点
        assertEquals(42L, saved.getOwnerId());
    }

    @Test
    void 本人空间选团队库归到我owner的团队() {
        CreateKnowledgeBaseCommand command = 创建命令();
        command.setKbType("team");
        command.setTeamId(100L);                     // 本人 owner 的团队
        登录用户(42L, 7L);                            // 当前在个人空间（本人 owner）
        when(teamDomainService.isOwner(7L, 42L)).thenReturn(true);   // 当前空间本人 owner -> 允许选
        when(teamDomainService.isOwner(100L, 42L)).thenReturn(true); // 目标团队本人 owner -> 放行
        可保存(66L);

        服务().create(command);

        ArgumentCaptor<KnowledgeBaseEntity> captor = ArgumentCaptor.forClass(KnowledgeBaseEntity.class);
        verify(knowledgeBaseRepository).save(captor.capture());
        KnowledgeBaseEntity saved = captor.getValue();
        assertEquals("team", saved.getKbType());
        assertEquals(100L, saved.getTeamId());       // 归到指定团队，与当前空间 7 无关
        assertEquals(42L, saved.getOwnerId());
    }

    @Test
    void 本人空间建团队库但目标团队非本人owner时拒绝() {
        CreateKnowledgeBaseCommand command = 创建命令();
        command.setKbType("team");
        command.setTeamId(999L);                     // 别人 owner 的团队
        登录用户(42L, 7L);
        when(teamDomainService.isOwner(7L, 42L)).thenReturn(true);
        when(teamDomainService.isOwner(999L, 42L)).thenReturn(false); // 目标非本人 owner

        assertThrows(BizException.class, () -> 服务().create(command));
        verify(knowledgeBaseRepository, never()).save(any(KnowledgeBaseEntity.class));
    }

    @Test
    void 本人空间建团队库但归属目标是个人空间时拒绝() {
        CreateKnowledgeBaseCommand command = 创建命令();
        command.setKbType("team");
        command.setTeamId(7L);                       // 目标恰好是本人的个人空间
        登录用户(42L, 7L);
        when(teamDomainService.isOwner(7L, 42L)).thenReturn(true);
        when(teamDomainService.isPersonalTeamById(7L)).thenReturn(true); // 个人空间不能当团队库归属

        assertThrows(BizException.class, () -> 服务().create(command));
        verify(knowledgeBaseRepository, never()).save(any(KnowledgeBaseEntity.class));
    }

    @Test
    void 本人空间建个人库但无个人空间锚点时拒绝() {
        CreateKnowledgeBaseCommand command = 创建命令();
        command.setKbType("personal");
        登录用户(42L, 7L);
        when(teamDomainService.isOwner(7L, 42L)).thenReturn(true);
        when(userRepository.findById(42L)).thenReturn(null); // 无个人空间锚点

        assertThrows(BizException.class, () -> 服务().create(command));
        verify(knowledgeBaseRepository, never()).save(any(KnowledgeBaseEntity.class));
    }

    @Test
    void 当前工作空间无法识别时建库直接拒绝() {
        CreateKnowledgeBaseCommand command = 创建命令();
        when(knowledgeBaseRepository.existsByCode("points-kb")).thenReturn(false);
        when(unifiedIdentityProvider.getCurrentUserId()).thenReturn(42L);
        when(unifiedIdentityProvider.getCurrentTeamId()).thenReturn(null);

        assertThrows(BizException.class, () -> 服务().create(command));
        verify(knowledgeBaseRepository, never()).save(any(KnowledgeBaseEntity.class));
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
                knowledgeItemDomainService, unifiedIdentityProvider, aclVersionService, teamDomainService,
                teamAuthorizationService, userRepository, modelRepository);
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

    /** 构造一个已登录用户及其当前工作空间。个人空间锚点由各用例按需 stub。 */
    private void 登录用户(Long userId, Long workspaceTeamId) {
        when(unifiedIdentityProvider.getCurrentUserId()).thenReturn(userId);
        when(unifiedIdentityProvider.getCurrentTeamId()).thenReturn(workspaceTeamId);
    }

    /** 给用户配置个人空间锚点（仅个人空间判定分支会读取）。 */
    private void 个人空间锚点(Long userId, Long personalTeamId) {
        UserEntity user = new UserEntity();
        user.setId(userId);
        user.setTeamId(personalTeamId);
        when(userRepository.findById(userId)).thenReturn(user);
    }

    /** mock save 回填主键并回传实体，便于断言归属字段。 */
    private void 可保存(Long id) {
        ModelEntity embedding = new ModelEntity();
        embedding.setModelCode("qwen3.7-text-embedding-flash");
        embedding.setDefaultDimension(1024);
        when(modelRepository.findDefaultByType("embedding")).thenReturn(embedding);
        when(knowledgeBaseRepository.save(any(KnowledgeBaseEntity.class))).thenAnswer(invocation -> {
            KnowledgeBaseEntity entity = invocation.getArgument(0);
            entity.setId(id);
            return entity;
        });
    }
}
