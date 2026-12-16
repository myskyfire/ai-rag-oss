package com.airag.application.item;

/**
 * 导入预览创建命令。文件字节与文本正文二选一。
 */
public class ImportPreviewCommand {

    private Long kbId;
    private String sourceType;
    private String url;
    private String sourceRef;
    private String fileName;
    private String contentType;
    private String parseMode;
    private String rawText;
    private byte[] rawBytes;
    private String rawObjectRef;
    private String configSnapshotJson;

    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
    public String getParseMode() { return parseMode; }
    public void setParseMode(String parseMode) { this.parseMode = parseMode; }
    public String getRawText() { return rawText; }
    public void setRawText(String rawText) { this.rawText = rawText; }
    public byte[] getRawBytes() { return rawBytes; }
    public void setRawBytes(byte[] rawBytes) { this.rawBytes = rawBytes; }
    public String getRawObjectRef() { return rawObjectRef; }
    public void setRawObjectRef(String rawObjectRef) { this.rawObjectRef = rawObjectRef; }
    public String getConfigSnapshotJson() { return configSnapshotJson; }
    public void setConfigSnapshotJson(String configSnapshotJson) { this.configSnapshotJson = configSnapshotJson; }
}
