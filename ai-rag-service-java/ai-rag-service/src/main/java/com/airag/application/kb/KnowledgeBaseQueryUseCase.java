package com.airag.application.kb;

import com.airag.common.response.PageVO;
import com.airag.domain.kb.service.KnowledgeBaseDomainService;
import com.airag.domain.kb.vo.KbConfigVO;
import com.airag.domain.kb.vo.KbMemberVO;
import com.airag.domain.kb.vo.KnowledgeBaseDetailVO;
import com.airag.domain.kb.vo.KnowledgeBaseSummaryVO;
import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.repository.UserRepository;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 知识库查询用例。
 *
 * @author Copilot
 * @since 2026-06-24
 */
@Component
public class KnowledgeBaseQueryUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(KnowledgeBaseQueryUseCase.class);

    private final KnowledgeBaseDomainService knowledgeBaseDomainService;
    private final UserRepository userRepository;

    public KnowledgeBaseQueryUseCase(KnowledgeBaseDomainService knowledgeBaseDomainService,
                                     UserRepository userRepository) {
        this.knowledgeBaseDomainService = knowledgeBaseDomainService;
        this.userRepository = userRepository;
    }

    /**
     * 带筛选分页的知识库列表（G-5）。
     */
    public PageVO<KnowledgeBaseSummaryVO> listPage(Long teamId, Long userId, String status, String keyword,
                                                    Integer pageNo, Integer pageSize) {
        return listPage(teamId, userId, status, keyword, null, null, pageNo, pageSize);
    }

    public PageVO<KnowledgeBaseSummaryVO> listPage(Long teamId, Long userId, String status, String keyword,
                                                    Long parentId, Integer pageNo, Integer pageSize) {
        return listPage(teamId, userId, status, keyword, parentId, null, pageNo, pageSize);
    }

    public PageVO<KnowledgeBaseSummaryVO> listPage(Long teamId, Long userId, String status, String keyword,
                                                    Long parentId, String kbType, Integer pageNo, Integer pageSize) {
        int pn = (pageNo != null && pageNo > 0) ? pageNo : 1;
        int ps = (pageSize != null && pageSize > 0) ? pageSize : 20;
        LOGGER.info("【知识库】分页查询知识库列表 | teamId={} | userId={} | status={} | keyword={} | parentId={} | kbType={} | pageNo={} | pageSize={}",
                teamId, userId, status, keyword, parentId, kbType, pn, ps);
        return knowledgeBaseDomainService.listByFilter(teamId, userId, status, keyword, parentId, kbType, pn, ps);
    }

    public List<KnowledgeBaseSummaryVO> list() {
        LOGGER.info("【知识库】查询知识库摘要列表");
        return knowledgeBaseDomainService.listSummaries();
    }

    public List<KnowledgeBaseDetailVO> listDetails() {
        LOGGER.info("【知识库】查询知识库详情列表");
        return knowledgeBaseDomainService.listDetails();
    }

    public KnowledgeBaseDetailVO get(Long kbId) {
        LOGGER.info("【知识库】查询知识库详情 | kbId={}", kbId);
        return knowledgeBaseDomainService.getDetail(kbId);
    }

    /**
     * 按 kbCode 查询知识库详情（V2.2 新增）。
     */
    public KnowledgeBaseDetailVO getByCode(String kbCode) {
        LOGGER.info("【知识库】按编码查询知识库 | kbCode={}", kbCode);
        return knowledgeBaseDomainService.getByCode(kbCode);
    }

    public KbConfigVO getConfig(Long kbId) {
        LOGGER.info("【知识库】查询知识库配置 | kbId={}", kbId);
        return knowledgeBaseDomainService.getConfig(kbId);
    }

    public List<KbMemberVO> listMembers(Long kbId) {
        LOGGER.info("【知识库】查询知识库成员 | kbId={}", kbId);
        List<KbMemberVO> members = knowledgeBaseDomainService.listMembers(kbId);
        // ACL 选择器与成员页需要显示名字而不是裸 userId；admin(user_id=0) 不在 sys_user，单独兜底。
        for (KbMemberVO member : members) {
            if (member.getUserId() != null && member.getUserId() == 0L) {
                member.setDisplayName("系统管理员");
                member.setUserName("admin");
                continue;
            }
            UserEntity user = userRepository.findById(member.getUserId());
            if (user != null) {
                member.setDisplayName(user.getDisplayName());
                member.setUserName(user.getUserName());
                member.setEmail(user.getEmail());
            }
        }
        return members;
    }

    /**
     * 获取知识库层级路径（面包屑）。
     */
    public List<KnowledgeBaseDetailVO> getPathChain(Long kbId) {
        LOGGER.info("【知识库】查询层级路径 | kbId={}", kbId);
        return knowledgeBaseDomainService.getPathChain(kbId);
    }
}
