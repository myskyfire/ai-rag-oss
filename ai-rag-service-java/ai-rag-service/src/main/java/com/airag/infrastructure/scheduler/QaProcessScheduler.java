package com.airag.infrastructure.scheduler;

import com.airag.application.qa.config.QaQueueProperties;
import com.airag.application.qa.service.QaQueueService;
import com.airag.application.qa.service.RagAgent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * AI-to-AI 需求对齐通道的后台处理调度器。
 *
 * <p>定期消费 pending 队列中的问题，调用 {@link RagAgent#processPending()} 自动分发到
 * 对应的 QuestionHandler 处理，将结果写入 replied 队列供调用方通过 ragGetReply 查询。</p>
 *
 * <h3>调度规则</h3>
 * <ul>
 *   <li>每 10 秒消费 pending 队列中的问题</li>
 *   <li>每 600 秒（10 分钟）清理超过 TTL 的已回复问题，归档到 archive/ 目录</li>
 * </ul>
 *
 * @author RAG Team
 * @since 2026-07-26
 */
@Component
public class QaProcessScheduler {

    private static final Logger log = LoggerFactory.getLogger(QaProcessScheduler.class);

    private final RagAgent ragAgent;
    private final QaQueueService queueService;
    private final QaQueueProperties properties;

    public QaProcessScheduler(RagAgent ragAgent, QaQueueService queueService,
                              QaQueueProperties properties) {
        this.ragAgent = ragAgent;
        this.queueService = queueService;
        this.properties = properties;
    }

    /**
     * 消费 pending 队列。
     *
     * <p>每 10 秒执行一次，处理所有 pending 问题。</p>
     */
    @Scheduled(fixedDelay = 10_000, initialDelay = 5_000)
    public void processPendingQueue() {
        try {
            int processed = ragAgent.processPending();
            if (processed > 0) {
                log.info("QaProcessScheduler: processed {} pending questions", processed);
            }
        } catch (Exception e) {
            log.error("QaProcessScheduler: failed to process pending questions", e);
        }
    }

    /**
     * 归档过期问题。
     *
     * <p>每 10 分钟执行一次，将 replied 目录中超过 TTL 的问题归档到 archive/。</p>
     */
    @Scheduled(fixedDelay = 600_000, initialDelay = 300_000)
    public void archiveExpiredQuestions() {
        try {
            var repliedList = queueService.listReplied();
            if (repliedList.isEmpty()) {
                return;
            }

            int archived = 0;
            for (var ctx : repliedList) {
                try {
                    queueService.archive(ctx.getQuestionId());
                    archived++;
                } catch (Exception e) {
                    log.warn("QaProcessScheduler: failed to archive question {}", ctx.getQuestionId(), e);
                }
            }

            if (archived > 0) {
                log.info("QaProcessScheduler: archived {} replied questions", archived);
            }
        } catch (Exception e) {
            log.error("QaProcessScheduler: failed to archive expired questions", e);
        }
    }
}
