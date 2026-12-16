package com.airag.application.faq;

import com.airag.domain.faq.dto.CreateFaqCommand;
import com.airag.domain.faq.dto.UpdateFaqCommand;
import com.airag.domain.faq.service.FaqDomainService;
import com.airag.domain.faq.vo.FaqDetailVO;
import com.airag.domain.faq.vo.ItemChunkVO;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class FaqUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(FaqUseCase.class);

    private final FaqDomainService faqDomainService;
    private final FaqNegativeGenerator faqNegativeGenerator;

    public FaqUseCase(FaqDomainService faqDomainService, FaqNegativeGenerator faqNegativeGenerator) {
        this.faqDomainService = faqDomainService;
        this.faqNegativeGenerator = faqNegativeGenerator;
    }

    public FaqDetailVO create(CreateFaqCommand command) {
        LOGGER.info("【FAQ】创建FAQ | kbId={} | question={}", command.getKbId(),
                command.getQuestion() != null ? command.getQuestion().substring(0, Math.min(command.getQuestion().length(), 50)) : "null");
        return faqDomainService.create(command);
    }

    public FaqDetailVO update(UpdateFaqCommand command) {
        LOGGER.info("【FAQ】更新FAQ | faqId={}", command.getFaqId());
        return faqDomainService.update(command);
    }

    public void delete(Long faqId) {
        LOGGER.info("【FAQ】删除FAQ | faqId={}", faqId);
        faqDomainService.delete(faqId);
    }

    public FaqDetailVO get(Long faqId) {
        return faqDomainService.get(faqId);
    }

    public List<FaqDetailVO> list(Long kbId, String productLine, String faqCategory) {
        return faqDomainService.list(kbId, productLine, faqCategory);
    }

    public List<ItemChunkVO> listChunks(Long itemId) {
        return faqDomainService.listChunks(itemId);
    }

    /** AI 生成反例问候选（仅返回候选，不写库）。 */
    public FaqNegativeGenerator.FaqNegativeSuggestion suggestNegatives(Long kbId, String question,
                                                                        String questionAlias, String answer) {
        LOGGER.info("【FAQ】请求AI生成反例问 | kbId={} | question={}", kbId,
                question != null ? question.substring(0, Math.min(question.length(), 50)) : "null");
        return faqNegativeGenerator.suggest(kbId, question, questionAlias, answer);
    }

    /** AI 生成相似问候选（仅返回候选，不写库）。 */
    public FaqNegativeGenerator.FaqAliasSuggestion suggestAliases(Long kbId, String question, String answer) {
        LOGGER.info("【FAQ】请求AI生成相似问 | kbId={} | question={}", kbId,
                question != null ? question.substring(0, Math.min(question.length(), 50)) : "null");
        return faqNegativeGenerator.suggestAliases(kbId, question, answer);
    }
}
