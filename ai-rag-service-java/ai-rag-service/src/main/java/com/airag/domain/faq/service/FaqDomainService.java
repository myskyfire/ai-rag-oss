package com.airag.domain.faq.service;

import com.airag.domain.faq.dto.CreateFaqCommand;
import com.airag.domain.faq.dto.UpdateFaqCommand;
import com.airag.domain.faq.vo.FaqDetailVO;
import com.airag.domain.faq.vo.ItemChunkVO;
import com.airag.infrastructure.entity.FaqEntity;
import com.airag.infrastructure.entity.ItemChunkEntity;
import com.airag.infrastructure.repository.FaqRepository;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * FAQ 领域服务。
 *
 * <p>设计依据：{@code RAG接口设计文档（HTTP-MCP）.md} §5.5</p>
 * <p>Repository 返回 Entity，DomainService 做 Entity→VO 映射。</p>
 *
 * @author Copilot
 * @since 2026-06-24
 */
@Service
public class FaqDomainService {

    private static final Logger LOGGER = LoggerFactory.getLogger(FaqDomainService.class);

    private final FaqRepository faqRepository;

    public FaqDomainService(FaqRepository faqRepository) {
        this.faqRepository = faqRepository;
    }

    /**
     * 创建 FAQ。
     *
     * @param command 创建命令
     * @return 新建的 FAQ 详情
     */
    public FaqDetailVO create(CreateFaqCommand command) {
        if (command.getQuestion() == null || command.getQuestion().trim().isEmpty()) {
            throw new IllegalArgumentException("question must not be blank");
        }
        if (command.getAnswer() == null || command.getAnswer().trim().isEmpty()) {
            throw new IllegalArgumentException("answer must not be blank");
        }
        FaqEntity entity = new FaqEntity();
        entity.setKbId(command.getKbId());
        entity.setItemId(command.getItemId());
        entity.setTeamId(command.getTeamId());
        entity.setQuestion(command.getQuestion());
        entity.setQuestionAlias(normalizeJsonList(command.getQuestionAlias()));
        entity.setNegativeQuestions(normalizeJsonList(command.getNegativeQuestions()));
        entity.setAnswer(command.getAnswer());
        entity.setAnswerSteps(command.getAnswerSteps());
        entity.setFaqCategory(command.getFaqCategory());
        entity.setProductLine(command.getProductLine());
        entity.setSourceType(command.getSourceType());
        entity.setSourceUrl(command.getSourceUrl());
        entity.setSourceDocKey(command.getSourceDocKey());
        entity.setVisibilityScope(command.getVisibilityScope());
        entity.setReviewStatus(normalizeReviewStatus(command.getReviewStatus()));
        entity.setEffectiveFrom(parseDateTime(command.getEffectiveFrom()));
        entity.setEffectiveTo(parseDateTime(command.getEffectiveTo()));
        entity.setStatus("active");
        entity.setIsDeleted(0);
        entity.setCreatedBy(command.getCreatedBy());
        entity.setOwnerId(command.getCreatedBy());
        FaqEntity saved = faqRepository.save(entity);
        LOGGER.info("【FAQ】FAQ已创建 | faqId={} | kbId={}", saved.getId(), saved.getKbId());
        return toVO(saved);
    }

    /**
     * 更新 FAQ。
     *
     * @param command 更新命令
     * @return 更新后的 FAQ 详情
     */
    public FaqDetailVO update(UpdateFaqCommand command) {
        FaqEntity existing = faqRepository.findById(command.getFaqId());
        existing.setQuestion(command.getQuestion());
        existing.setQuestionAlias(normalizeJsonList(command.getQuestionAlias()));
        existing.setNegativeQuestions(normalizeJsonList(command.getNegativeQuestions()));
        existing.setAnswer(command.getAnswer());
        existing.setAnswerSteps(command.getAnswerSteps());
        existing.setFaqCategory(command.getFaqCategory());
        existing.setProductLine(command.getProductLine());
        existing.setVisibilityScope(command.getVisibilityScope());
        if (command.getReviewStatus() != null) {
            existing.setReviewStatus(normalizeReviewStatus(command.getReviewStatus()));
        }
        if (command.getEffectiveFrom() != null) {
            existing.setEffectiveFrom(parseDateTime(command.getEffectiveFrom()));
        }
        if (command.getEffectiveTo() != null) {
            existing.setEffectiveTo(parseDateTime(command.getEffectiveTo()));
        }
        FaqEntity updated = faqRepository.update(existing);
        LOGGER.info("【FAQ】FAQ已更新 | faqId={}", updated.getId());
        return toVO(updated);
    }

    /**
     * 删除 FAQ。
     *
     * @param faqId FAQ ID
     */
    public void delete(Long faqId) {
        faqRepository.softDelete(faqId);
        LOGGER.info("【FAQ】FAQ已删除 | faqId={}", faqId);
    }

    /**
     * 查询单个 FAQ。
     *
     * @param faqId FAQ ID
     * @return FAQ 详情
     */
    public FaqDetailVO get(Long faqId) {
        return toVO(faqRepository.findById(faqId));
    }

    /**
     * 按知识库查询 FAQ 列表。
     *
     * @param kbId 知识库 ID（可选）
     * @return FAQ 列表
     */
    public List<FaqDetailVO> list(Long kbId, String productLine, String faqCategory) {
        List<FaqEntity> entities = faqRepository.listByKbId(kbId, productLine, faqCategory);
        List<FaqDetailVO> vos = new ArrayList<>(entities.size());
        for (FaqEntity e : entities) {
            vos.add(toVO(e));
        }
        return vos;
    }

    /**
     * 查询 FAQ 关联的切片列表。
     *
     * @param itemId 知识对象 ID
     * @return 切片列表
     */
    public List<ItemChunkVO> listChunks(Long itemId) {
        List<ItemChunkEntity> entities = faqRepository.listChunksByItemId(itemId);
        List<ItemChunkVO> vos = new ArrayList<>(entities.size());
        for (ItemChunkEntity e : entities) {
            ItemChunkVO vo = new ItemChunkVO();
            vo.setId(e.getId());
            vo.setItemId(e.getItemId());
            vo.setKbId(e.getKbId());
            vo.setChunkText(e.getChunkText());
            vo.setChunkNo(e.getChunkNo());
            vo.setChunkType(e.getChunkType() != null ? e.getChunkType().getCode() : null);
            vo.setSectionTitle(e.getSectionTitle());
            vo.setSourcePage(e.getSourcePage());
            vo.setChunkSummary(e.getChunkSummary());
            vo.setCharCount(e.getCharCount());
            vos.add(vo);
        }
        return vos;
    }

    /**
     * Entity → VO 转换。
     */
    private static FaqDetailVO toVO(FaqEntity entity) {
        FaqDetailVO vo = new FaqDetailVO();
        vo.setId(entity.getId());
        vo.setKbId(entity.getKbId());
        vo.setItemId(entity.getItemId());
        vo.setQuestion(entity.getQuestion());
        vo.setQuestionAlias(entity.getQuestionAlias());
        vo.setNegativeQuestions(entity.getNegativeQuestions());
        vo.setAnswer(entity.getAnswer());
        vo.setAnswerSteps(entity.getAnswerSteps());
        vo.setFaqCategory(entity.getFaqCategory());
        vo.setProductLine(entity.getProductLine());
        vo.setSourceType(entity.getSourceType());
        vo.setSourceUrl(entity.getSourceUrl());
        vo.setSourceDocKey(entity.getSourceDocKey());
        vo.setVisibilityScope(entity.getVisibilityScope());
        vo.setVersionNo(entity.getVersionNo());
        vo.setStatus(entity.getStatus());
        vo.setReviewStatus(entity.getReviewStatus());
        vo.setEffectiveFrom(formatDateTime(entity.getEffectiveFrom()));
        vo.setEffectiveTo(formatDateTime(entity.getEffectiveTo()));
        return vo;
    }

    /**
     * 把前端的分号分隔字符串归一化为 JSON 数组文本（question_alias / negative_questions 是 JSON 列）。
     * 已是 JSON 数组则原样保留；空返回 null。
     */
    private static String normalizeJsonList(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("[")) {
            return trimmed;
        }
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (String part : trimmed.split(";")) {
            if (!part.isBlank()) {
                parts.add(part.trim());
            }
        }
        return parts.isEmpty() ? null : cn.hutool.json.JSONUtil.toJsonStr(parts);
    }

    /**
     * 审批态词表归一化：统一到 published/in_review/draft，兼容 FAQ 旧词表 approved/pending/rejected。
     * 新写入一律用统一词表；存量旧值在检索侧（FaqRepository）已做兼容，不迁移数据。
     * 空值默认 published（向后兼容原 approved 默认行为）。
     */
    public static String normalizeReviewStatus(String value) {
        if (value == null || value.isBlank()) {
            return "published";
        }
        return switch (value.trim().toLowerCase()) {
            case "approved", "pass", "通过" -> "published";
            case "pending", "reviewing" -> "in_review";
            case "rejected", "fail", "驳回" -> "draft";
            default -> value.trim().toLowerCase();
        };
    }

    /** 解析前端 ISO datetime 字符串；空/非法返回 null（不阻断主流程）。 */
    private static java.time.LocalDateTime parseDateTime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return java.time.LocalDateTime.parse(value);
        } catch (Exception e) {
            try {
                return java.time.LocalDateTime.parse(value.replace("T", " ").substring(0, 19),
                        java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            } catch (Exception ignored) {
                LOGGER.warn("【FAQ】时间字段解析失败，按空处理 | value={}", value);
                return null;
            }
        }
    }

    private static String formatDateTime(java.time.LocalDateTime value) {
        return value != null ? value.toString() : null;
    }
}
