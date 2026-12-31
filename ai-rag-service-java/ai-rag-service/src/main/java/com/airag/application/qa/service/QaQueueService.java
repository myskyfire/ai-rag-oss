package com.airag.application.qa.service;

import tools.jackson.databind.ObjectMapper;
import com.airag.application.qa.QuestionContext;
import com.airag.application.qa.ReplyQueryResult;
import com.airag.application.qa.config.QaQueueProperties;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * QA 文件队列服务 — 负责 pending/replied/archive 目录下的文件读写。
 *
 * <p>所有操作都是同步、线程安全的（基于文件系统原子操作）。</p>
 *
 * @author RAG Team
 * @since 2026-07-26
 */
@Service
public class QaQueueService {

    private static final Logger log = LoggerFactory.getLogger(QaQueueService.class);

    /** 文件名格式：q_{callerSystem}_{timestamp}_{random}.json */
    private static final Pattern SAFE_FILENAME = Pattern.compile("^q_[a-z0-9]+_[0-9]+_[a-z0-9]+\\.json$");

    /** questionId 格式 */
    private static final Pattern SAFE_QUESTION_ID = Pattern.compile("^q_[a-z0-9]+_[0-9]+_[a-z0-9]+$");

    /** callerSystem 安全校验 */
    private static final Pattern SAFE_CALLER_SYSTEM = Pattern.compile("^[a-z][a-z0-9_-]{0,31}$");

    private final QaQueueProperties properties;
    private final ObjectMapper objectMapper;

    public QaQueueService(QaQueueProperties properties) {
        this.properties = properties;
        this.objectMapper = new ObjectMapper();
    }

    // ==================== 提交问题 ====================

    /**
     * 将问题写入 pending 队列。
     *
     * @param ctx 问题上下文（questionId 为空时自动生成）
     * @return 填充了 questionId、status、submittedAt 的问题上下文
     */
    public QuestionContext submit(QuestionContext ctx) {
        validateCallerSystem(ctx.getCallerSystem());

        // 生成 questionId
        if (ctx.getQuestionId() == null || ctx.getQuestionId().isEmpty()) {
            ctx.setQuestionId(generateQuestionId(ctx.getCallerSystem()));
        } else {
            validateQuestionId(ctx.getQuestionId(), ctx.getCallerSystem());
        }

        // 填充元数据
        ctx.setStatus("pending");
        if (ctx.getSubmittedAt() == null) {
            ctx.setSubmittedAt(Instant.now());
        }
        ctx.setReplyRound(0);
        ctx.setReply(null);
        ctx.setHumanReview(null);

        // 检查 pending 队列容量
        checkPendingCapacity();

        // 写入文件
        Path pendingDir = getPendingDir();
        String filename = ctx.getQuestionId() + ".json";
        Path filePath = pendingDir.resolve(filename);

        try {
            ensureDir(pendingDir);
            String json = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(ctx);
            Files.write(filePath, json.getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            log.info("Question submitted: {} -> {}", ctx.getQuestionId(), filePath);
            return ctx;
        } catch (FileAlreadyExistsException e) {
            throw new BizException(ErrorCodes.CONFLICT,
                    "问题已存在: " + ctx.getQuestionId() + "（同一 callerSystem 每秒最多提交一个问题）");
        } catch (IOException e) {
            throw new BizException(ErrorCodes.SYSTEM_ERROR,
                    "写入问题文件失败: " + e.getMessage());
        }
    }

    // ==================== 查询回复 ====================

    /**
     * 查询问题的回复状态。
     *
     * <p>查询顺序：replied/ → pending/ → not_found</p>
     *
     * @param questionId 问题 ID
     * @param callerSystem 调用方系统标识（用于隔离校验）
     * @return 回复查询结果
     */
    public ReplyQueryResult getReply(String questionId, String callerSystem) {
        return getReply(questionId, callerSystem, null);
    }

    /**
     * 带用户级隔离校验的回复查询。
     *
     * <p>系统级隔离（callerSystem）由 questionId 校验保证；用户级隔离由文件内 AuthInfo
     * 的 isolationKey（subject+actor）与请求方隔离键比对保证，防止同一平台不同终端用户
     * （或不同数字员工）串接上下文。校验不通过统一返回 not_found，不泄漏问题存在性。</p>
     *
     * @param isolationKey 当前请求方隔离键；null 表示存量调用（如未激活 AuthInfo 的老问题），跳过用户级校验
     */
    public ReplyQueryResult getReply(String questionId, String callerSystem, String isolationKey) {
        validateQuestionId(questionId, callerSystem);

        String filename = questionId + ".json";

        // 1. 先查 replied/
        Path repliedPath = getRepliedDir().resolve(filename);
        if (Files.exists(repliedPath)) {
            QuestionContext ctx = readQuestionFile(repliedPath);
            if (!isOwnerAllowed(ctx, isolationKey)) {
                return ReplyQueryResult.notFound();
            }
            return ReplyQueryResult.replied(ctx);
        }

        // 2. 再查 pending/
        Path pendingPath = getPendingDir().resolve(filename);
        if (Files.exists(pendingPath)) {
            QuestionContext ctx = readQuestionFile(pendingPath);
            if (!isOwnerAllowed(ctx, isolationKey)) {
                return ReplyQueryResult.notFound();
            }
            return ReplyQueryResult.pending();
        }

        // 3. 都不存在
        return ReplyQueryResult.notFound();
    }

    /**
     * 用户级归属校验。
     *
     * <p>规则（保守、向后兼容）：
     * <ol>
     *   <li>请求方未提供 isolationKey（存量调用）→ 放行；</li>
     *   <li>问题文件未记录 AuthInfo（存量问题）→ 放行；</li>
     *   <li>问题文件记录了 AuthInfo 但 isolationKey 为空（无 subject 的匿名问题）→ 放行；</li>
     *   <li>双方都有隔离键 → 必须精确相等才放行。</li>
     * </ol>
     */
    private boolean isOwnerAllowed(QuestionContext ctx, String requesterIsolationKey) {
        if (requesterIsolationKey == null) {
            return true;
        }
        QuestionContext.AuthInfo auth = ctx.getAuthInfo();
        if (auth == null) {
            return true;
        }
        String ownerKey = auth.isolationKey();
        if (ownerKey == null || ownerKey.isEmpty()) {
            return true;
        }
        return ownerKey.equals(requesterIsolationKey);
    }

    // ==================== 队列管理（内部/管理端使用） ====================

    /**
     * 列出 pending 队列中的所有问题。
     */
    public List<QuestionContext> listPending() {
        return listDir(getPendingDir());
    }

    /**
     * 列出所有已回复的问题。
     */
    public List<QuestionContext> listReplied() {
        return listDir(getRepliedDir());
    }

    /**
     * 将问题从 pending 移到 replied（Agent 处理完成后调用）。
     */
    public QuestionContext moveToReplied(QuestionContext ctx) {
        validateQuestionId(ctx.getQuestionId(), ctx.getCallerSystem());

        Path pendingPath = getPendingDir().resolve(ctx.getQuestionId() + ".json");
        Path repliedPath = getRepliedDir().resolve(ctx.getQuestionId() + ".json");

        if (!Files.exists(pendingPath)) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND,
                    "pending 中未找到问题: " + ctx.getQuestionId());
        }

        try {
            ensureDir(getRepliedDir());
            String json = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(ctx);
            Files.write(repliedPath, json.getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            Files.delete(pendingPath);
            log.info("Question moved to replied: {}", ctx.getQuestionId());
            return ctx;
        } catch (FileAlreadyExistsException e) {
            // replied 中已存在，更新它
            try {
                String json = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(ctx);
                Files.write(repliedPath, json.getBytes(StandardCharsets.UTF_8),
                        StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
                Files.deleteIfExists(pendingPath);
                log.info("Question reply updated: {}", ctx.getQuestionId());
                return ctx;
            } catch (IOException e2) {
                throw new BizException(ErrorCodes.SYSTEM_ERROR,
                        "更新回复文件失败: " + e2.getMessage());
            }
        } catch (IOException e) {
            throw new BizException(ErrorCodes.SYSTEM_ERROR,
                    "移动问题到 replied 失败: " + e.getMessage());
        }
    }

    /**
     * 将问题归档到 archive/{YYYY-MM}/ 目录。
     */
    public void archive(String questionId) {
        if (!SAFE_QUESTION_ID.matcher(questionId).matches()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "无效的 questionId 格式: " + questionId);
        }

        String filename = questionId + ".json";

        // 先从 replied 找，再从 pending 找
        Path sourcePath = null;
        Path repliedPath = getRepliedDir().resolve(filename);
        Path pendingPath = getPendingDir().resolve(filename);

        if (Files.exists(repliedPath)) {
            sourcePath = repliedPath;
        } else if (Files.exists(pendingPath)) {
            sourcePath = pendingPath;
        } else {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND,
                    "未找到问题: " + questionId);
        }

        // 归档到 archive/{YYYY-MM}/
        QuestionContext ctx = readQuestionFile(sourcePath);
        Instant date = ctx.getSubmittedAt() != null ? ctx.getSubmittedAt() : Instant.now();
        String month = date.toString().substring(0, 7); // "2026-07"
        Path archiveDir = getArchiveDir().resolve(month);

        try {
            ensureDir(archiveDir);
            Files.move(sourcePath, archiveDir.resolve(filename),
                    StandardCopyOption.REPLACE_EXISTING);
            log.info("Question archived: {}", questionId);
        } catch (IOException e) {
            throw new BizException(ErrorCodes.SYSTEM_ERROR,
                    "归档问题失败: " + e.getMessage());
        }
    }

    /**
     * 按 {@code rag.qa.question-ttl-days} 归档超过存活期的问题（pending 与 replied 均处理）。
     *
     * <p>幂等：已归档问题不再位于 pending/replied，重复调用不会重复处理；单个文件失败只记录日志，
     * 不阻断其他问题，也不删除数据。</p>
     *
     * @return 本次成功归档的问题数
     */
    public int archiveExpiredQuestions() {
        int ttlDays = properties.getQuestionTtlDays();
        if (ttlDays <= 0) {
            log.warn("QaQueueService: invalid questionTtlDays={}, skip TTL archive", ttlDays);
            return 0;
        }
        Instant cutoff = Instant.now().minus(ttlDays, ChronoUnit.DAYS);
        int archived = 0;
        List<QuestionContext> candidates = new java.util.ArrayList<>(listReplied());
        candidates.addAll(listPending());
        for (QuestionContext ctx : candidates) {
            if (ctx.getSubmittedAt() == null || !ctx.getSubmittedAt().isBefore(cutoff)) {
                continue;
            }
            try {
                archive(ctx.getQuestionId());
                archived++;
            } catch (Exception e) {
                log.warn("QaQueueService: failed to archive expired question {}", ctx.getQuestionId(), e);
            }
        }
        return archived;
    }

    // ==================== ID 生成 ====================

    /**
     * 生成问题 ID：q_{callerSystem}_{epochSecond}_{random8}
     */
    private String generateQuestionId(String callerSystem) {
        long timestamp = Instant.now().getEpochSecond();
        String random = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        return String.format("q_%s_%d_%s", callerSystem, timestamp, random);
    }

    // ==================== 校验 ====================

    /**
     * 校验 callerSystem 合法性，防止路径遍历攻击。
     */
    private void validateCallerSystem(String callerSystem) {
        if (callerSystem == null || !SAFE_CALLER_SYSTEM.matcher(callerSystem).matches()) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "无效的 callerSystem: " + callerSystem + "（仅允许小写字母、数字、下划线和连字符，最长32字符）");
        }
    }

    /**
     * 校验 questionId 合法性和调用方隔离。
     *
     * <p>校验规则：
     * <ol>
     *   <li>文件名只允许 q_{callerSystem}_{timestamp}_{random} 格式</li>
     *   <li>questionId 中的 callerSystem 必须与调用方一致（防止跨系统读取）</li>
     * </ol>
     */
    private void validateQuestionId(String questionId, String callerSystem) {
        if (questionId == null || !SAFE_QUESTION_ID.matcher(questionId).matches()) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "无效的 questionId 格式: " + questionId);
        }

        // 调用方隔离：questionId 中的 callerSystem 必须与当前调用方一致
        String idCallerSystem = extractCallerSystem(questionId);
        if (!idCallerSystem.equals(callerSystem)) {
            throw new BizException(ErrorCodes.FORBIDDEN,
                    "无权访问其他调用方的问题: " + questionId);
        }
    }

    /**
     * 从 questionId 中提取 callerSystem。
     * 格式：q_{callerSystem}_{timestamp}_{random}
     */
    private String extractCallerSystem(String questionId) {
        // 去掉 "q_" 前缀，然后按 "_" 分割，第二部分开始是 timestamp
        // 但 callerSystem 本身可能包含下划线（如 "ai_ops"）
        // 所以：去掉 "q_" 前缀，找到最后一个 "_" + 数字 的位置作为 timestamp 开始
        String body = questionId.substring(2); // 去掉 "q_"
        // timestamp 是纯数字，找到第一个 "_" 后跟纯数字的位置
        int firstUnderscore = body.indexOf('_');
        if (firstUnderscore < 0) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "无效的 questionId 格式: " + questionId);
        }
        // callerSystem 是从开头到包含数字+下划线之前的部分
        // 格式: {callerSystem}_{timestamp}_{random}
        // 从后往前找：最后一个 _ 后是 random（字母数字），倒数第二个 _ 后是 timestamp（纯数字）
        String[] parts = body.split("_");
        // parts: [callerSystem, ..., timestamp, random]
        // callerSystem 可能含下划线，所以需要重组
        if (parts.length < 3) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "无效的 questionId 格式: " + questionId);
        }
        // 最后两个是 timestamp 和 random
        // callerSystem 是前面所有部分用 "_" 连接
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length - 2; i++) {
            if (i > 0) sb.append('_');
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    // ==================== 目录/文件工具 ====================

    private Path resolveQueuePath(String subDir) {
        // queueBasePath 相对于项目根目录
        return Paths.get(properties.getQueueBasePath(), subDir).toAbsolutePath();
    }

    private Path getPendingDir() {
        return resolveQueuePath("pending");
    }

    private Path getRepliedDir() {
        return resolveQueuePath("replied");
    }

    private Path getArchiveDir() {
        return resolveQueuePath("archive");
    }

    private void ensureDir(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            Files.createDirectories(dir);
        }
    }

    private QuestionContext readQuestionFile(Path filePath) {
        try {
            String json = new String(Files.readAllBytes(filePath), StandardCharsets.UTF_8);
            return objectMapper.readValue(json, QuestionContext.class);
        } catch (IOException e) {
            throw new BizException(ErrorCodes.SYSTEM_ERROR,
                    "读取问题文件失败: " + filePath + " - " + e.getMessage());
        }
    }

    private List<QuestionContext> listDir(Path dir) {
        if (!Files.exists(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .filter(p -> !p.getFileName().toString().startsWith("."))
                    .sorted(Comparator.comparing(Path::getFileName))
                    .map(this::readQuestionFile)
                    .collect(Collectors.toList());
        } catch (IOException e) {
            log.warn("Failed to list directory: {}", dir, e);
            return List.of();
        }
    }

    /**
     * 检查 pending 队列容量，超过限制时拒绝。
     */
    private void checkPendingCapacity() {
        Path pendingDir = getPendingDir();
        if (!Files.exists(pendingDir)) {
            return;
        }
        try (Stream<Path> files = Files.list(pendingDir)) {
            long count = files.filter(p -> p.getFileName().toString().endsWith(".json")).count();
            if (count >= properties.getMaxPendingSize()) {
                throw new BizException(ErrorCodes.TOO_MANY_REQUESTS,
                        "Pending 队列已满（" + properties.getMaxPendingSize() + "），请稍后重试");
            }
        } catch (BizException e) {
            throw e;
        } catch (IOException e) {
            log.warn("Failed to check pending capacity", e);
        }
    }
}
