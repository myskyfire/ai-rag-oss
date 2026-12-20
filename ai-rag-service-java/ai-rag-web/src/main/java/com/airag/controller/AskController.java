package com.airag.controller;

import com.airag.application.search.AskUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.controller.request.AskRequest;
import com.airag.domain.search.dto.AskCommand;
import com.airag.domain.search.vo.AskResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 问答接口。
 *
 * <p>v2.1 新增 SSE 流式问答 {@code GET /rag/ask/stream}（ask_stream）：
 * 检索与 prompt 组装逻辑与 {@code POST /rag/ask} 一致，LLM 答案增量推送。</p>
 */
@RestController
@RequestMapping("/rag/ask")
public class AskController {

    private static final Logger LOGGER = LoggerFactory.getLogger(AskController.class);

    /** SSE 超时时间：10 分钟（与 Chatbot SSE 一致） */
    private static final long SSE_TIMEOUT_MS = 10 * 60 * 1000L;

    private final AskUseCase askUseCase;

    /** 问答流式推理专用后台线程池（守护线程，随进程退出） */
    private final ExecutorService streamExecutor = Executors.newCachedThreadPool(
        r -> {
            Thread t = new Thread(r, "ask-stream");
            t.setDaemon(true);
            return t;
        });

    public AskController(AskUseCase askUseCase) {
        this.askUseCase = askUseCase;
    }

    @PostMapping
    public ApiResponse<AskResponse> ask(@Valid @RequestBody AskRequest request) {
        LOGGER.info("【问答】收到问答请求 | query={} | kbIds={} | needSearchOnly={}",
                request.getQuery(), request.getKbIds(), request.getNeedSearchOnly());
        AskCommand command = new AskCommand();
        command.setQuery(request.getQuery());
        command.setKbIds(request.getKbIds());
        command.setTopK(request.getTopK());
        command.setContextLimit(request.getContextLimit());
        command.setNeedSearchOnly(request.getNeedSearchOnly());
        command.setNeedReferences(request.getNeedReferences());
        command.setSearchOverrides(request.getSearchOverrides());
        command.setConversationId(request.getConversationId());
        command.setImageBase64(request.getImageBase64());
        command.setImageMime(request.getImageMime());
        command.setImages(request.getImages());
        command.setImageMode(request.getImageMode());
        command.setOcrEnabled(request.getOcrEnabled());
        AskResponse response = askUseCase.ask(command);
        LOGGER.info("【问答】问答完成 | answerLength={} | searchOnly={}",
                response.getAnswer() != null ? response.getAnswer().length() : 0,
                request.getNeedSearchOnly());
        return ApiResponse.success(response, TraceIdHolder.getOrCreate());
    }

    /**
     * SSE 流式问答（POST 版，支持图文/多图/OCR 模式）。
     *
     * <p>与 {@link #ask(AskRequest)} 共用同一请求体与管线，仅答案以 SSE 增量推送。
     * 事件类型：text（delta）/ references（hits）/ done（queryLogId + usage）/ error（message）。</p>
     */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamPost(@Valid @RequestBody AskRequest request) {
        LOGGER.info("【问答】POST SSE流式问答开始 | query={} | images={} | imageMode={}",
                request.getQuery(), request.getImages() == null ? 0 : request.getImages().size(),
                request.getImageMode());
        AskCommand command = new AskCommand();
        command.setQuery(request.getQuery());
        command.setKbIds(request.getKbIds());
        command.setTopK(request.getTopK());
        command.setContextLimit(request.getContextLimit());
        command.setNeedSearchOnly(request.getNeedSearchOnly());
        command.setNeedReferences(request.getNeedReferences() != null ? request.getNeedReferences() : Boolean.TRUE);
        command.setSearchOverrides(request.getSearchOverrides());
        command.setConversationId(request.getConversationId());
        command.setImageBase64(request.getImageBase64());
        command.setImageMime(request.getImageMime());
        command.setImages(request.getImages());
        command.setImageMode(request.getImageMode());
        command.setOcrEnabled(request.getOcrEnabled());

        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        streamExecutor.execute(() -> askUseCase.askStream(command, emitter));
        emitter.onTimeout(emitter::complete);
        emitter.onError(e -> LOGGER.warn("ask_stream_post emitter error", e));
        return emitter;
    }

    /**
     * SSE 流式问答（ask_stream，GET 兼容端点）。
     *
     * <p>事件类型：text（delta）/ references（hits）/ done（queryLogId + usage）/ error（message）。</p>
     *
     * @param query 查询文本（必填）
     * @param kbIds 知识库 ID 列表，逗号分隔（可选，空则全库）
     * @param topK 检索条数上限（可选，默认 8，最大 20）
     * @param contextLimit 送入 LLM 的上下文条数（可选，默认 6）
     */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(
            @RequestParam("query") String query,
            @RequestParam(value = "kbIds", required = false) String kbIds,
            @RequestParam(value = "topK", required = false) Integer topK,
            @RequestParam(value = "contextLimit", required = false) Integer contextLimit,
            @RequestParam(value = "conversationId", required = false) String conversationId) {

        LOGGER.info("【问答】SSE流式问答开始 | queryLen={} | kbIds={} | topK={}",
                query != null ? query.length() : 0, kbIds, topK);

        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);

        AskCommand command = new AskCommand();
        command.setQuery(query);
        command.setKbIds(parseKbIds(kbIds));
        command.setTopK(topK);
        command.setContextLimit(contextLimit);
        command.setNeedReferences(Boolean.TRUE);
        command.setConversationId(conversationId);

        streamExecutor.execute(() -> askUseCase.askStream(command, emitter));

        emitter.onTimeout(emitter::complete);
        emitter.onError(e -> LOGGER.warn("ask_stream emitter error", e));
        return emitter;
    }

    private List<Long> parseKbIds(String kbIds) {
        List<Long> result = new ArrayList<>();
        if (kbIds == null || kbIds.isBlank()) {
            return result;
        }
        for (String part : kbIds.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                try {
                    result.add(Long.parseLong(trimmed));
                } catch (NumberFormatException e) {
                    LOGGER.warn("Invalid kbId in stream request: {}", trimmed);
                }
            }
        }
        return result;
    }
}
