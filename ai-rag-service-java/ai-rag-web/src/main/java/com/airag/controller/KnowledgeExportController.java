package com.airag.controller;

import com.airag.application.item.KnowledgeExportUseCase;
import com.airag.application.item.KnowledgeExportUseCase.ExportResult;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/**
 * 结构化数据导出接口（P1-8）。
 *
 * <p>GET /rag/export?kbId=&category=item|faq&format=json|csv
 * 返回文件下载（Content-Disposition attachment），KB 范围受权限收敛保护。</p>
 */
@RestController
@RequestMapping("/rag/export")
public class KnowledgeExportController {

    private final KnowledgeExportUseCase exportUseCase;

    public KnowledgeExportController(KnowledgeExportUseCase exportUseCase) {
        this.exportUseCase = exportUseCase;
    }

    @GetMapping
    public ResponseEntity<byte[]> export(
            @RequestParam("kbId") Long kbId,
            @RequestParam(value = "category", required = false, defaultValue = "item") String category,
            @RequestParam(value = "format", required = false, defaultValue = "json") String format) {
        ExportResult result = exportUseCase.export(kbId, category, format);
        byte[] body = result.content().getBytes(StandardCharsets.UTF_8);
        String mime = result.mimeType().startsWith("text/csv")
                ? "text/csv;charset=UTF-8" : "application/json;charset=UTF-8";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + result.fileName() + "\"")
                .contentType(MediaType.parseMediaType(mime))
                .body(body);
    }
}
