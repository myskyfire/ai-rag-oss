package com.airag.application.item;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * KnowledgeItemQueryUseCase 测试：原文预览的二进制文件判定。
 */
class KnowledgeItemQueryUseCaseTest {

    @Test
    void binaryExtensionsAreDetected() {
        String[] files = {
                "a.pdf", "a.PDF", "slides.pptx", "old.ppt", "doc.docx", "doc.doc",
                "sheet.xlsx", "sheet.xls", "pic.png", "pic.JPG", "scan.tiff", "img.webp"
        };
        for (String f : files) {
            assertTrue(KnowledgeItemQueryUseCase.isBinaryFile(f, null), "should be binary: " + f);
        }
    }

    @Test
    void textExtensionsAreNotBinary() {
        String[] files = {"a.txt", "notes.md", "page.html", "data.csv", "config.json", "x.xml"};
        for (String f : files) {
            assertFalse(KnowledgeItemQueryUseCase.isBinaryFile(f, null), "should be text: " + f);
        }
    }

    @Test
    void contentTypeFallbackWhenNoFileName() {
        assertTrue(KnowledgeItemQueryUseCase.isBinaryFile(null, "image/png"));
        assertTrue(KnowledgeItemQueryUseCase.isBinaryFile("", "application/pdf"));
        assertTrue(KnowledgeItemQueryUseCase.isBinaryFile(null,
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"));
        assertFalse(KnowledgeItemQueryUseCase.isBinaryFile(null, "text/plain"));
        assertFalse(KnowledgeItemQueryUseCase.isBinaryFile(null, "text/markdown"));
    }

    @Test
    void fileNameTakesPrecedenceOverContentType() {
        // 文件名是 .txt 时即便 contentType 缺失也不算二进制
        assertFalse(KnowledgeItemQueryUseCase.isBinaryFile("note.txt", null));
        // 文件名是 .pdf 时即便 contentType 缺失也算二进制
        assertTrue(KnowledgeItemQueryUseCase.isBinaryFile("doc.pdf", null));
    }
}
