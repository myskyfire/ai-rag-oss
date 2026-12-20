package com.airag.application.review;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.PageVO;
import com.airag.framework.auth.service.PermissionHelper;
import com.airag.infrastructure.entity.AnswerReviewEntity;
import com.airag.infrastructure.repository.AnswerReviewRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 答案人工审核（P2-16 可运行骨架）。
 *
 * <p>默认关闭（{@code rag.answer.review-enabled=false}）：关闭时 submit 直接返回 null，
 * 问答链路不受影响。开启后答案先入队，审核通过才对外可见。</p>
 */
@Component
public class AnswerReviewUseCase {

    @Value("${rag.answer.review-enabled:false}")
    private boolean enabled = false;

    private final AnswerReviewRepository repository;

    public AnswerReviewUseCase(AnswerReviewRepository repository) {
        this.repository = repository;
    }

    public boolean isEnabled() { return enabled; }

    /** 把答案提交到审核队列，返回审核记录；未开启返回 null。 */
    public AnswerReviewEntity submit(Long queryLogId, String traceId, Long userId, Long kbId,
                                     String question, String answer) {
        if (!enabled) return null;
        AnswerReviewEntity entity = new AnswerReviewEntity();
        entity.setQueryLogId(queryLogId);
        entity.setTraceId(traceId);
        entity.setUserId(userId);
        entity.setKbId(kbId);
        entity.setQuestion(question);
        entity.setAnswer(answer);
        return repository.save(entity);
    }

    public PageVO<AnswerReviewEntity> queue(String status, int pageNo, int pageSize) {
        requireAdmin();
        return PageVO.of(pageNo, pageSize, repository.count(status), repository.queue(status, pageNo, pageSize));
    }

    /** 审核（仅管理员）；重复审核由 Repository 的 status=pending 条件保证幂等。 */
    public void review(Long id, boolean approve, String comment) {
        requireAdmin();
        AnswerReviewEntity entity = repository.findById(id);
        if (entity == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "审核记录不存在");
        }
        repository.review(id, approve ? "approved" : "rejected", PermissionHelper.getCurrentUserId(), comment);
    }

    private void requireAdmin() {
        if (!PermissionHelper.isTeamAdmin()) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅管理员可操作审核队列");
        }
    }
}
