package com.airag.application.qa.service;

import com.airag.application.qa.QuestionContext;
import com.airag.application.qa.config.QaQueueProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * QA 队列 30 天 TTL 清理回归测试。
 */
class QaQueueServiceTtlTest {

    @TempDir
    Path tempDir;

    private QaQueueService newService(int ttlDays) {
        QaQueueProperties properties = new QaQueueProperties();
        properties.setQueueBasePath(tempDir.toString());
        properties.setQuestionTtlDays(ttlDays);
        return new QaQueueService(properties);
    }

    private QuestionContext ctx(String caller, Instant submittedAt) {
        QuestionContext ctx = new QuestionContext();
        ctx.setCallerSystem(caller);
        ctx.setQuestionType("usage_guide");
        ctx.setQuestion("test question");
        ctx.setSubmittedAt(submittedAt);
        return ctx;
    }

    @Test
    @DisplayName("只归档超过 TTL 的 pending/replied 问题，未过期问题保持原状且重复执行幂等")
    void shouldArchiveOnlyExpiredQuestionsIdempotently() throws Exception {
        QaQueueService service = newService(30);
        Instant now = Instant.now();
        Instant old = now.minus(31, ChronoUnit.DAYS);

        QuestionContext expiredPending = service.submit(ctx("sysa", old));
        QuestionContext freshPending = service.submit(ctx("sysa", now));
        QuestionContext expiredReplied = service.submit(ctx("sysa", old));
        service.moveToReplied(expiredReplied);
        QuestionContext freshReplied = service.submit(ctx("sysa", now));
        service.moveToReplied(freshReplied);

        int archived = service.archiveExpiredQuestions();
        assertEquals(2, archived, "应只归档两条过期问题");

        // 未过期问题仍在原队列
        assertTrue(Files.exists(tempDir.resolve("pending").resolve(freshPending.getQuestionId() + ".json")));
        assertTrue(Files.exists(tempDir.resolve("replied").resolve(freshReplied.getQuestionId() + ".json")));
        assertFalse(Files.exists(tempDir.resolve("pending").resolve(expiredPending.getQuestionId() + ".json")));
        assertFalse(Files.exists(tempDir.resolve("replied").resolve(expiredReplied.getQuestionId() + ".json")));

        // 过期问题落到 archive/{YYYY-MM}/
        assertTrue(Files.exists(archivePath(expiredPending)));
        assertTrue(Files.exists(archivePath(expiredReplied)));

        // 幂等：再次执行不重复归档
        assertEquals(0, service.archiveExpiredQuestions());
        assertTrue(Files.exists(tempDir.resolve("pending").resolve(freshPending.getQuestionId() + ".json")));
        assertTrue(Files.exists(tempDir.resolve("replied").resolve(freshReplied.getQuestionId() + ".json")));
    }

    @Test
    @DisplayName("TTL 配置非法时跳过清理，不误删问题")
    void shouldSkipWhenTtlInvalid() {
        QaQueueService service = newService(0);
        QuestionContext oldPending = service.submit(ctx("sysa", Instant.now().minus(60, ChronoUnit.DAYS)));

        assertEquals(0, service.archiveExpiredQuestions());
        assertTrue(Files.exists(tempDir.resolve("pending").resolve(oldPending.getQuestionId() + ".json")));
    }

    private Path archivePath(QuestionContext ctx) {
        String month = ctx.getSubmittedAt().toString().substring(0, 7);
        return tempDir.resolve("archive").resolve(month).resolve(ctx.getQuestionId() + ".json");
    }
}