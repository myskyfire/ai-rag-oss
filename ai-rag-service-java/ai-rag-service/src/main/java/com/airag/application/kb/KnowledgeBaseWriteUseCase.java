package com.airag.application.kb;

import com.airag.domain.kb.dto.CreateKnowledgeBaseCommand;
import com.airag.domain.kb.dto.UpdateKnowledgeBaseCommand;
import com.airag.domain.kb.service.KnowledgeBaseDomainService;
import com.airag.domain.kb.vo.KbConfigVO;
import com.airag.domain.kb.vo.KbMemberVO;
import com.airag.domain.kb.vo.KnowledgeBaseDetailVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 知识库写用例。
 *
 * @author Copilot
 * @since 2026-06-23
 */
@Component
public class KnowledgeBaseWriteUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(KnowledgeBaseWriteUseCase.class);

    private final KnowledgeBaseDomainService knowledgeBaseDomainService;

    public KnowledgeBaseWriteUseCase(KnowledgeBaseDomainService knowledgeBaseDomainService) {
        this.knowledgeBaseDomainService = knowledgeBaseDomainService;
    }

    public KnowledgeBaseDetailVO create(CreateKnowledgeBaseCommand command) {
        LOGGER.info("【知识库】创建知识库 | kbCode={} | kbName={} | kbType={}", command.getKbCode(), command.getKbName(), command.getKbType());
        KnowledgeBaseDetailVO result = knowledgeBaseDomainService.create(command);
        LOGGER.info("【知识库】知识库已创建 | kbId={}", result.getId());
        return result;
    }

    public KnowledgeBaseDetailVO update(Long kbId, UpdateKnowledgeBaseCommand command) {
        LOGGER.info("【知识库】更新知识库 | kbId={}", kbId);
        return knowledgeBaseDomainService.update(kbId, command);
    }

    public void delete(Long kbId) {
        LOGGER.info("【知识库】删除知识库 | kbId={}", kbId);
        knowledgeBaseDomainService.delete(kbId);
    }

    public KbConfigVO updateConfig(Long kbId, KbConfigVO config) {
        return knowledgeBaseDomainService.updateConfig(kbId, config);
    }

    public KbMemberVO addMember(Long kbId, Long userId, String memberRole) {
        return knowledgeBaseDomainService.addMember(kbId, userId, memberRole);
    }

    public void removeMember(Long kbId, Long userId) {
        knowledgeBaseDomainService.removeMember(kbId, userId);
    }

    public KnowledgeBaseDetailVO createFolder(String kbCode, String name, Long parentId) {
        return knowledgeBaseDomainService.createFolder(kbCode, name, parentId);
    }
}