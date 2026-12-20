package com.airag.domain.search.dto;

/**
 * 图文问答的单张图片输入（领域层 DTO）。
 *
 * <p>base64 可带 {@code data:image/png;base64,} 前缀；mime 可为空，
 * 为空时由 MultimodalImageSupport 从 data URI 解析或回退默认 image/png。</p>
 */
public class ImageInput {

    /** 图片内容（base64，可带 data URI 前缀）。 */
    private String base64;

    /** 图片 MIME，可为空。 */
    private String mime;

    public ImageInput() {
    }

    public ImageInput(String base64, String mime) {
        this.base64 = base64;
        this.mime = mime;
    }

    public String getBase64() { return base64; }
    public void setBase64(String base64) { this.base64 = base64; }
    public String getMime() { return mime; }
    public void setMime(String mime) { this.mime = mime; }
}
