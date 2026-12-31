package com.airag.controller;

import com.airag.application.item.ImportPreviewCommand;
import com.airag.application.item.ImportPreviewCommitCommand;
import com.airag.application.item.ImportPreviewUseCase;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.item.vo.AsyncOperationResultVO;
import com.airag.domain.item.vo.ImportPreviewVO;
import java.io.IOException;
import jakarta.validation.Valid;
import org.slf4j.Logger; 
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 导入前真实解析预览接口。预览不写 item/向量/索引，确认提交后才走正式入库链路。
 */
@RestController
@RequestMapping("/rag/import-previews")
public class ImportPreviewController {

    private static final Logger LOGGER = LoggerFactory.getLogger(ImportPreviewController.class);

    /** 预览仅做解析采样，文件字节需经 base64 下发 Python，限制 20MB；大文件请直接导入。 */
    private static final long PREVIEW_MAX_FILE_SIZE_BYTES = 20L * 1024 * 1024;

    private final ImportPreviewUseCase importPreviewUseCase;

    public ImportPreviewController(ImportPreviewUseCase importPreviewUseCase) {
        this.importPreviewUseCase = importPreviewUseCase;
    }

    /** 文件上传预览。 */
    @PostMapping(path = "/file", consumes = "multipart/form-data")
    public ApiResponse<ImportPreviewVO> previewFile(@ModelAttribute ImportPreviewFileForm form,
                                                    @RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "file is required");
        }
        if (file.getSize() > PREVIEW_MAX_FILE_SIZE_BYTES) {
            throw new BizException(ErrorCodes.FILE_TOO_LARGE,
                "预览解析仅支持 20MB 以内文件，大文件请直接导入（跳过预览）");
        }
        try {
            ImportPreviewCommand command = new ImportPreviewCommand();
            command.setKbId(form.getKbId());
            command.setSourceType("upload");
            command.setFileName(file.getOriginalFilename());
            command.setContentType(file.getContentType());
            command.setRawBytes(file.getBytes());
            command.setParseMode(form.getParseMode());
            command.setConfigSnapshotJson(form.getConfigSnapshotJson());
            return ApiResponse.success(importPreviewUseCase.create(command), TraceIdHolder.getOrCreate());
        } catch (IOException e) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "read upload file failed");
        }
    }

    /** 文本预览。 */
    @PostMapping(path = "/text", consumes = "application/json")
    public ApiResponse<ImportPreviewVO> previewText(@Valid @RequestBody ImportPreviewTextRequest request) {
        ImportPreviewCommand command = new ImportPreviewCommand();
        command.setKbId(request.getKbId());
        command.setSourceType(request.getSourceType() == null ? "api_push" : request.getSourceType());
        command.setRawText(request.getContent());
        command.setFileName(request.getItemTitle());
        command.setParseMode("text");
        command.setConfigSnapshotJson(request.getConfigSnapshotJson());
        return ApiResponse.success(importPreviewUseCase.create(command), TraceIdHolder.getOrCreate());
    }

    /** URL 预览（服务端受控抓取）。 */
    @PostMapping(path = "/url", consumes = "application/json")
    public ApiResponse<ImportPreviewVO> previewUrl(@Valid @RequestBody ImportPreviewUrlRequest request) {
        ImportPreviewCommand command = new ImportPreviewCommand();
        command.setKbId(request.getKbId());
        command.setSourceType("url_import");
        command.setUrl(request.getUrl());
        command.setConfigSnapshotJson(request.getConfigSnapshotJson());
        return ApiResponse.success(importPreviewUseCase.create(command), TraceIdHolder.getOrCreate());
    }

    /** 查询预览结果。 */
    @GetMapping("/{previewId}")
    public ApiResponse<ImportPreviewVO> get(@PathVariable("previewId") Long previewId) {
        return ApiResponse.success(importPreviewUseCase.get(previewId), TraceIdHolder.getOrCreate());
    }

    /** 确认导入。 */
    @PostMapping("/{previewId}/commit")
    public ApiResponse<AsyncOperationResultVO> commit(@PathVariable("previewId") Long previewId,
                                                      @RequestBody(required = false) ImportPreviewCommitCommand command) {
        ImportPreviewCommitCommand effective = command == null ? new ImportPreviewCommitCommand() : command;
        return ApiResponse.success(importPreviewUseCase.commit(previewId, effective), TraceIdHolder.getOrCreate());
    }

    // ==================== 请求模型 ====================

    public static class ImportPreviewFileForm {
        private Long kbId;
        private String parseMode;
        private String configSnapshotJson;
        public Long getKbId() { return kbId; }
        public void setKbId(Long kbId) { this.kbId = kbId; }
        public String getParseMode() { return parseMode; }
        public void setParseMode(String parseMode) { this.parseMode = parseMode; }
        public String getConfigSnapshotJson() { return configSnapshotJson; }
        public void setConfigSnapshotJson(String configSnapshotJson) { this.configSnapshotJson = configSnapshotJson; }
    }

    public static class ImportPreviewTextRequest {
        private Long kbId;
        private String sourceType;
        private String itemTitle;
        private String content;
        private String configSnapshotJson;
        public Long getKbId() { return kbId; }
        public void setKbId(Long kbId) { this.kbId = kbId; }
        public String getSourceType() { return sourceType; }
        public void setSourceType(String sourceType) { this.sourceType = sourceType; }
        public String getItemTitle() { return itemTitle; }
        public void setItemTitle(String itemTitle) { this.itemTitle = itemTitle; }
        public String getContent() { return content; }
        public void setContent(String content) { this.content = content; }
        public String getConfigSnapshotJson() { return configSnapshotJson; }
        public void setConfigSnapshotJson(String configSnapshotJson) { this.configSnapshotJson = configSnapshotJson; }
    }

    public static class ImportPreviewUrlRequest {
        private Long kbId;
        private String url;
        private String configSnapshotJson;
        public Long getKbId() { return kbId; }
        public void setKbId(Long kbId) { this.kbId = kbId; }
        public String getUrl() { return url; }
        public void setUrl(String url) { this.url = url; }
        public String getConfigSnapshotJson() { return configSnapshotJson; }
        public void setConfigSnapshotJson(String configSnapshotJson) { this.configSnapshotJson = configSnapshotJson; }
    }
}
