package com.airag.application.item;

import com.airag.application.review.LifecycleReviewUseCase;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.item.dto.CreateKnowledgeItemCommand;
import com.airag.domain.item.dto.UpdateKnowledgeItemCommand;
import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.domain.item.vo.AsyncOperationResultVO;
import com.airag.domain.item.vo.ChunkRevisionVO;
import com.airag.domain.item.vo.ItemVersionVO;
import com.airag.domain.item.vo.KnowledgeItemDetailVO;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 知识对象写用例。
 *
 * <p>设计依据：{@code RAG异步任务与状态机设计文档.md}、{@code RAG索引双写一致性与可靠性设计文档.md}</p>
 *
 * @author Copilot
 * @since 2026-06-24
 */
@Component
public class KnowledgeItemWriteUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(KnowledgeItemWriteUseCase.class);

    private final KnowledgeItemDomainService knowledgeItemDomainService;

    /** 删除审批入口：可选注入，缺席时退化为直接删除（兼容旧单测）。 */
    private LifecycleReviewUseCase lifecycleReviewUseCase;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setLifecycleReviewUseCase(LifecycleReviewUseCase lifecycleReviewUseCase) {
        this.lifecycleReviewUseCase = lifecycleReviewUseCase;
    }

    public KnowledgeItemWriteUseCase(KnowledgeItemDomainService knowledgeItemDomainService) {
        this.knowledgeItemDomainService = knowledgeItemDomainService;
    }

    public AsyncOperationResultVO createUploadedItem(CreateKnowledgeItemCommand command) {
        LOGGER.info("【知识条目】创建上传对象 | kbId={} | itemTitle={} | knowledgeType={}",
                command.getKbId(), command.getItemTitle(), command.getKnowledgeType());
        return knowledgeItemDomainService.createUploadedItem(command);
    }

    /** 上传前重复预检（方案乙前置硬卡）：只传 MD5，不传文件。 */
    public Map<String, Object> checkDuplicate(Long kbId, String md5) {
        return knowledgeItemDomainService.checkDuplicateByHash(kbId, md5);
    }

    public AsyncOperationResultVO createTextItem(CreateKnowledgeItemCommand command) {
        LOGGER.info("【知识条目】创建文本对象 | kbId={} | itemTitle={} | sourceType={}",
                command.getKbId(), command.getItemTitle(), command.getSourceType());
        return knowledgeItemDomainService.createTextItem(command);
    }

    public KnowledgeItemDetailVO updateItem(Long itemId, UpdateKnowledgeItemCommand command) {
        LOGGER.info("【知识条目】更新对象 | itemId={}", itemId);
        return knowledgeItemDomainService.updateItem(itemId, command);
    }

    public void deleteItem(Long itemId) {
        LOGGER.info("【知识条目】删除对象 | itemId={}", itemId);
        if (lifecycleReviewUseCase != null) {
            // 接入删除审批：已发布且团队开审批时先转 pending_delete 待裁决，
            // 未发布态直接删除；拒绝时必须显式抛出，杜绝静默 200 却未删除。
            var result = lifecycleReviewUseCase.requestDelete(itemId);
            LOGGER.info("【知识条目】删除请求处理完成 | itemId={} | ok={} | to={} | msg={}",
                    itemId, result.ok(), result.to(), result.message());
            if (!result.ok()) {
                throw new BizException(ErrorCodes.BAD_REQUEST,
                        result.message() == null ? "删除请求被拒绝" : result.message());
            }
            return;
        }
        knowledgeItemDomainService.deleteItem(itemId);
    }

    public AsyncOperationResultVO reindex(Long itemId) {
        LOGGER.info("【知识条目】重建索引 | itemId={}", itemId);
        return knowledgeItemDomainService.reindex(itemId);
    }

    /**
     * 查询知识对象版本列表（G-1）。
     *
     * @param itemId 知识对象 ID
     * @return 版本列表
     */
    public List<ItemVersionVO> listVersions(Long itemId) {
        return knowledgeItemDomainService.listVersions(itemId);
    }

    /**
     * 回滚知识对象到历史版本（G-2）。
     *
     * @param itemId    知识对象 ID
     * @param versionNo 目标版本号
     * @return 异步操作结果
     */
    public AsyncOperationResultVO rollback(Long itemId, String versionNo) {
        LOGGER.info("【知识条目】回滚版本 | itemId={} | versionNo={}", itemId, versionNo);
        return knowledgeItemDomainService.rollbackItem(itemId, versionNo);
    }

    /**
     * 取消尚未到点的版本排期。
     */
    public boolean cancelSchedule(Long itemId, String versionNo) {
        LOGGER.info("【知识条目】取消版本排期 | itemId={} | versionNo={}", itemId, versionNo);
        return knowledgeItemDomainService.cancelScheduledEffective(itemId, versionNo);
    }

    public AsyncOperationResultVO updateChunk(Long itemId, Long chunkId, String chunkText) {
        LOGGER.info("【知识条目】更新切片 | itemId={} | chunkId={}", itemId, chunkId);
        return knowledgeItemDomainService.updateChunk(itemId, chunkId, chunkText);
    }

    public AsyncOperationResultVO deleteChunk(Long itemId, Long chunkId) {
        LOGGER.info("【知识条目】删除切片 | itemId={} | chunkId={}", itemId, chunkId);
        return knowledgeItemDomainService.deleteChunk(itemId, chunkId);
    }

    /**
     * 查询分块历史修订快照。
     */
    public List<ChunkRevisionVO> listChunkRevisions(Long itemId, Long chunkId) {
        return knowledgeItemDomainService.listChunkRevisions(itemId, chunkId);
    }

    /**
     * 回滚分块到指定快照。
     */
    public AsyncOperationResultVO rollbackChunk(Long itemId, Long chunkId, Long revisionId) {
        LOGGER.info("【知识条目】回滚切片 | itemId={} | chunkId={} | revisionId={}", itemId, chunkId, revisionId);
        return knowledgeItemDomainService.rollbackChunk(itemId, chunkId, revisionId);
    }

    /**
     * 批量重解析知识库。
     */
    public Map<String, Object> reparseByKb(Long kbId, List<Long> itemIds) {
        LOGGER.info("【知识条目】批量重解析 | kbId={} | itemIds={}", kbId, itemIds);
        return knowledgeItemDomainService.reparseByKb(kbId, itemIds);
    }

    /**
     * 创建文件夹。
     */
    public KnowledgeItemDetailVO createFolder(Long kbId, String name, Long parentId) {
        LOGGER.info("【知识条目】创建文件夹 | kbId={} | name={} | parentId={}", kbId, name, parentId);
        return knowledgeItemDomainService.createFolder(kbId, name, parentId);
    }

    /**
     * 移动知识对象到目标文件夹。
     */
    public void moveItem(Long itemId, Long targetParentId) {
        LOGGER.info("【知识条目】移动对象 | itemId={} | targetParentId={}", itemId, targetParentId);
        knowledgeItemDomainService.moveItem(itemId, targetParentId);
    }

    /**
     * 重命名知识对象。
     */
    public void renameItem(Long itemId, String newName) {
        LOGGER.info("【知识条目】重命名对象 | itemId={} | newName={}", itemId, newName);
        knowledgeItemDomainService.renameItem(itemId, newName);
    }
}
