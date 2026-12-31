package com.airag.domain.item.service;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Map;
import java.util.function.Supplier;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 文件上传安全校验器。
 * <p>
 * 四层防御体系：
 * <ol>
 *   <li>扩展名白名单 — 只允许常见文档/图片/压缩包格式</li>
 *   <li>MIME 类型校验 — Content-Type 必须与扩展名匹配</li>
 *   <li>文件头魔数校验 — 读取文件头部字节，校验真实格式</li>
 *   <li>病毒扫描 — ClamAV clamd INSTREAM 协议（{@link ClamAvVirusScanner}），默认关闭</li>
 * </ol>
 * </p>
 *
 * @author Copilot
 * @since 2026-08-06
 */
@Component
public class FileSecurityValidator {

    private static final Logger log = LoggerFactory.getLogger(FileSecurityValidator.class);

    // ---- 可配置白名单 ----

    /** 允许的文件扩展名（小写，不含点号），可通过配置中心或环境变量覆盖。
     *  文档格式清单对齐 WeKnora（44 种），Python 解析侧与前端 accept 保持一致。 */
    @Value("${rag.security.file.allowed-extensions:pdf,doc,docx,docm,odt,rtf,epub,txt,md,markdown,xmind,html,htm,mhtml,csv,xls,xlsx,xlsm,ods,ppt,pptx,pptm,odp,json,xml,log,jpg,jpeg,png,gif,bmp,tiff,tif,webp,svg,ico,zip,rar,7z,gz,tar,mp3,wav,m4a,flac,ogg,aac}")
    private String allowedExtensionsConfig;

    /** 是否启用魔数校验（默认启用） */
    @Value("${rag.security.file.magic-number-check:true}")
    private boolean magicNumberCheckEnabled;

    /** 是否启用病毒扫描（默认关闭，需要部署 ClamAV） */
    @Value("${rag.security.file.virus-scan:false}")
    private boolean virusScanEnabled;

    /** 最大文件名长度（默认 255 字符） */
    @Value("${rag.security.file.max-filename-length:255}")
    private int maxFilenameLength;

    // ---- 魔数签名表 ----

    private static final Map<String, byte[][]> MAGIC_SIGNATURES = new HashMap<>();
    static {
        // PDF: %PDF-
        MAGIC_SIGNATURES.put("pdf", new byte[][]{{0x25, 0x50, 0x44, 0x46, 0x2D}});
        // PNG
        MAGIC_SIGNATURES.put("png", new byte[][]{{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A}});
        // JPEG: FF D8 FF
        MAGIC_SIGNATURES.put("jpg", new byte[][]{{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF}});
        MAGIC_SIGNATURES.put("jpeg", new byte[][]{{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF}});
        // GIF: GIF87a / GIF89a
        MAGIC_SIGNATURES.put("gif", new byte[][]{
            {0x47, 0x49, 0x46, 0x38, 0x37, 0x61},
            {0x47, 0x49, 0x46, 0x38, 0x39, 0x61}
        });
        // BMP: BM
        MAGIC_SIGNATURES.put("bmp", new byte[][]{{0x42, 0x4D}});
        // TIFF: II*<NUL> / MM<NUL>*
        MAGIC_SIGNATURES.put("tiff", new byte[][]{
            {0x49, 0x49, 0x2A, 0x00},
            {0x4D, 0x4D, 0x00, 0x2A}
        });
        MAGIC_SIGNATURES.put("tif", new byte[][]{
            {0x49, 0x49, 0x2A, 0x00},
            {0x4D, 0x4D, 0x00, 0x2A}
        });
        // WEBP: RIFF....WEBP
        MAGIC_SIGNATURES.put("webp", new byte[][]{{0x52, 0x49, 0x46, 0x46}});
        // ICO
        MAGIC_SIGNATURES.put("ico", new byte[][]{{0x00, 0x00, 0x01, 0x00}});
        // SVG — text-based, skip magic check
        // ZIP / OOXML (docx/xlsx/pptx) / JAR: PK\x03\x04
        MAGIC_SIGNATURES.put("zip", new byte[][]{{0x50, 0x4B, 0x03, 0x04}});
        MAGIC_SIGNATURES.put("docx", new byte[][]{{0x50, 0x4B, 0x03, 0x04}});
        MAGIC_SIGNATURES.put("xlsx", new byte[][]{{0x50, 0x4B, 0x03, 0x04}});
        MAGIC_SIGNATURES.put("pptx", new byte[][]{{0x50, 0x4B, 0x03, 0x04}});
        // RAR: Rar!\x1A\x07
        MAGIC_SIGNATURES.put("rar", new byte[][]{{0x52, 0x61, 0x72, 0x21, 0x1A, 0x07}});
        // 7Z: 7z\xBC\xAF'\x1C
        MAGIC_SIGNATURES.put("7z", new byte[][]{{0x37, 0x7A, (byte) 0xBC, (byte) 0xAF, 0x27, 0x1C}});
        // GZ: \x1F\x8B
        MAGIC_SIGNATURES.put("gz", new byte[][]{{0x1F, (byte) 0x8B}});
        // MS Office OLE2 (doc/xls/ppt): D0 CF 11 E0 A1 B1 1A E1
        MAGIC_SIGNATURES.put("doc", new byte[][]{{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1}});
        MAGIC_SIGNATURES.put("xls", new byte[][]{{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1}});
        MAGIC_SIGNATURES.put("ppt", new byte[][]{{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1}});
        // RTF: {\rtf
        MAGIC_SIGNATURES.put("rtf", new byte[][]{{0x7B, 0x5C, 0x72, 0x74, 0x66}});
        // ZIP 家族（OOXML 宏格式 / OpenDocument / EPUB / XMind）: PK\x03\x04
        MAGIC_SIGNATURES.put("docm", new byte[][]{{0x50, 0x4B, 0x03, 0x04}});
        MAGIC_SIGNATURES.put("xlsm", new byte[][]{{0x50, 0x4B, 0x03, 0x04}});
        MAGIC_SIGNATURES.put("pptm", new byte[][]{{0x50, 0x4B, 0x03, 0x04}});
        MAGIC_SIGNATURES.put("odt", new byte[][]{{0x50, 0x4B, 0x03, 0x04}});
        MAGIC_SIGNATURES.put("ods", new byte[][]{{0x50, 0x4B, 0x03, 0x04}});
        MAGIC_SIGNATURES.put("odp", new byte[][]{{0x50, 0x4B, 0x03, 0x04}});
        MAGIC_SIGNATURES.put("epub", new byte[][]{{0x50, 0x4B, 0x03, 0x04}});
        MAGIC_SIGNATURES.put("xmind", new byte[][]{{0x50, 0x4B, 0x03, 0x04}});
    }

    // ---- 纯文本/无头格式，不参与魔数校验 ----
    private static final Set<String> TEXT_FORMATS = new HashSet<>(Arrays.asList(
        "txt", "csv", "md", "markdown", "json", "xml", "log", "svg",
        "html", "htm", "mhtml"
    ));

    // ---- MIME 类型映射 ----
    private static final Map<String, Set<String>> EXTENSION_TO_MIME = new HashMap<>();
    static {
        EXTENSION_TO_MIME.put("pdf", setOf("application/pdf"));
        EXTENSION_TO_MIME.put("doc", setOf("application/msword"));
        EXTENSION_TO_MIME.put("docx", setOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document"));
        EXTENSION_TO_MIME.put("xls", setOf("application/vnd.ms-excel"));
        EXTENSION_TO_MIME.put("xlsx", setOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        EXTENSION_TO_MIME.put("ppt", setOf("application/vnd.ms-powerpoint"));
        EXTENSION_TO_MIME.put("pptx", setOf("application/vnd.openxmlformats-officedocument.presentationml.presentation"));
        EXTENSION_TO_MIME.put("txt", setOf("text/plain"));
        EXTENSION_TO_MIME.put("csv", setOf("text/csv", "text/plain", "application/csv"));
        EXTENSION_TO_MIME.put("md", setOf("text/markdown", "text/plain"));
        EXTENSION_TO_MIME.put("markdown", setOf("text/markdown", "text/plain"));
        EXTENSION_TO_MIME.put("json", setOf("application/json", "text/plain"));
        // WeKnora 对齐：扩展文档格式
        // 这些格式已有魔数校验兜底，MIME 放宽接受 octet-stream，避免浏览器推断差异误拦截
        EXTENSION_TO_MIME.put("docm", setOf("application/vnd.ms-word.document.macroEnabled.12", "application/octet-stream"));
        EXTENSION_TO_MIME.put("xlsm", setOf("application/vnd.ms-excel.sheet.macroEnabled.12", "application/octet-stream"));
        EXTENSION_TO_MIME.put("pptm", setOf("application/vnd.ms-powerpoint.presentation.macroEnabled.12", "application/octet-stream"));
        EXTENSION_TO_MIME.put("odt", setOf("application/vnd.oasis.opendocument.text", "application/octet-stream"));
        EXTENSION_TO_MIME.put("ods", setOf("application/vnd.oasis.opendocument.spreadsheet", "application/octet-stream"));
        EXTENSION_TO_MIME.put("odp", setOf("application/vnd.oasis.opendocument.presentation", "application/octet-stream"));
        EXTENSION_TO_MIME.put("epub", setOf("application/epub+zip", "application/octet-stream"));
        EXTENSION_TO_MIME.put("xmind", setOf("application/zip", "application/x-xmind", "application/octet-stream"));
        EXTENSION_TO_MIME.put("rtf", setOf("application/rtf", "text/rtf", "application/octet-stream"));
        EXTENSION_TO_MIME.put("html", setOf("text/html"));
        EXTENSION_TO_MIME.put("htm", setOf("text/html"));
        EXTENSION_TO_MIME.put("mhtml", setOf("multipart/related", "message/rfc822", "text/html"));
        EXTENSION_TO_MIME.put("xml", setOf("application/xml", "text/xml", "text/plain"));
        EXTENSION_TO_MIME.put("log", setOf("text/plain"));
        EXTENSION_TO_MIME.put("jpg", setOf("image/jpeg"));
        EXTENSION_TO_MIME.put("jpeg", setOf("image/jpeg"));
        EXTENSION_TO_MIME.put("png", setOf("image/png"));
        EXTENSION_TO_MIME.put("gif", setOf("image/gif"));
        EXTENSION_TO_MIME.put("bmp", setOf("image/bmp"));
        EXTENSION_TO_MIME.put("webp", setOf("image/webp"));
        EXTENSION_TO_MIME.put("svg", setOf("image/svg+xml"));
        EXTENSION_TO_MIME.put("ico", setOf("image/x-icon", "image/vnd.microsoft.icon"));
        EXTENSION_TO_MIME.put("tiff", setOf("image/tiff"));
        EXTENSION_TO_MIME.put("tif", setOf("image/tiff"));
        EXTENSION_TO_MIME.put("zip", setOf("application/zip", "application/x-zip-compressed"));
        EXTENSION_TO_MIME.put("rar", setOf("application/x-rar-compressed", "application/vnd.rar"));
        EXTENSION_TO_MIME.put("7z", setOf("application/x-7z-compressed"));
        EXTENSION_TO_MIME.put("gz", setOf("application/gzip", "application/x-gzip"));
        EXTENSION_TO_MIME.put("tar", setOf("application/x-tar"));
    }

    @SafeVarargs
    private static Set<String> setOf(String... values) {
        return new HashSet<>(Arrays.asList(values));
    }

    // ======== 入口方法 ========

    /**
     * 对上传文件执行完整安全校验。
     *
     * @param fileName    文件原始名称
     * @param contentType HTTP Content-Type 头
     * @param fileBytes   文件字节数组
     * @throws BizException 任一校验层失败时抛出
     */
    public void validate(String fileName, String contentType, byte[] fileBytes) {
        if (fileBytes == null || fileBytes.length == 0) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "文件内容不能为空");
        }
        String extension = validateBasics(fileName, contentType);

        // 第 4 层：魔数校验
        if (magicNumberCheckEnabled && !TEXT_FORMATS.contains(extension)) {
            validateMagicNumber(fileName, extension, fileBytes);
        }

        // 第 5 层：病毒扫描（ClamAV）
        if (virusScanEnabled) {
            virusScan(fileName, fileBytes);
        }

        log.debug("文件安全校验通过: name={}, ext={}, size={}bytes", fileName, extension, fileBytes.length);
    }

    /**
     * 大文件流式安全校验：只读取文件头做魔数校验，不把整份文件加载进堆。
     *
     * <p>名称/扩展名/MIME 校验与 {@link #validate(String, String, byte[])} 完全一致；
     * 病毒扫描启用时另开一条流走 ClamAV INSTREAM 分块传输。</p>
     *
     * @param fileName        原始文件名
     * @param contentType     HTTP Content-Type
     * @param streamSupplier  每次 get() 返回一条新流
     * @param fileSize        文件字节数
     */
    public void validateHeader(String fileName, String contentType,
                               Supplier<InputStream> streamSupplier, long fileSize) {
        if (fileSize <= 0) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "文件内容不能为空");
        }
        String extension = validateBasics(fileName, contentType);
        if (magicNumberCheckEnabled && !TEXT_FORMATS.contains(extension)) {
            byte[] head = new byte[64];
            int read;
            try (InputStream in = streamSupplier.get()) {
                read = readHead(in, head);
            } catch (IOException e) {
                throw new BizException(ErrorCodes.SYSTEM_EXECUTION_ERROR, "Read upload file failed");
            }
            validateMagicNumber(fileName, extension, Arrays.copyOf(head, read));
        }
        if (virusScanEnabled) {
            try (InputStream in = streamSupplier.get()) {
                virusScan(fileName, in, fileSize);
            } catch (IOException e) {
                throw new BizException(ErrorCodes.SYSTEM_EXECUTION_ERROR, "Read upload file failed");
            }
        }
        log.debug("文件流式安全校验通过: name={}, ext={}, size={}bytes", fileName, extension, fileSize);
    }

    private String validateBasics(String fileName, String contentType) {
        if (fileName == null || fileName.isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "文件名不能为空");
        }
        // 第 1 层：文件名长度校验
        if (fileName.length() > maxFilenameLength) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                String.format("文件名过长（最大 %d 字符）", maxFilenameLength));
        }
        // 第 2 层：扩展名白名单
        String extension = extractExtension(fileName);
        Set<String> allowedExtensions = parseAllowedExtensions();
        if (!allowedExtensions.contains(extension)) {
            throw new BizException(ErrorCodes.FILE_TYPE_NOT_ALLOWED,
                String.format("不支持的文件类型 .%s，允许的类型：%s", extension, String.join(", ", allowedExtensions)));
        }
        // 第 3 层：MIME 类型校验
        if (contentType != null && !contentType.isBlank()) {
            validateMimeType(fileName, extension, contentType.toLowerCase(Locale.ROOT));
        }
        return extension;
    }

    private static int readHead(InputStream in, byte[] head) throws IOException {
        int total = 0;
        while (total < head.length) {
            int n = in.read(head, total, head.length - total);
            if (n == -1) {
                break;
            }
            total += n;
        }
        return total;
    }

    // ======== 扩展名处理 ========

    private String extractExtension(String fileName) {
        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex < 0 || dotIndex == fileName.length() - 1) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "无法识别文件扩展名");
        }
        return fileName.substring(dotIndex + 1).toLowerCase(Locale.ROOT);
    }

    private Set<String> parseAllowedExtensions() {
        Set<String> result = new HashSet<>();
        for (String ext : allowedExtensionsConfig.split(",")) {
            String trimmed = ext.trim().toLowerCase(Locale.ROOT);
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }

    // ======== MIME 校验 ========

    private void validateMimeType(String fileName, String extension, String contentType) {
        Set<String> expectedMimes = EXTENSION_TO_MIME.get(extension);
        if (expectedMimes == null) {
            // 未注册 MIME 映射的扩展名，跳过 MIME 校验
            return;
        }
        // 去掉 charset 等参数，只比较主类型
        String mimeBase = contentType.contains(";") ? contentType.substring(0, contentType.indexOf(';')).trim() : contentType;
        if (!expectedMimes.contains(mimeBase)) {
            throw new BizException(ErrorCodes.FILE_TYPE_MISMATCH,
                String.format("文件类型不匹配：%s 的 MIME 应为 %s，实际为 %s",
                    fileName, String.join("/", expectedMimes), mimeBase));
        }
    }

    // ======== 魔数校验 ========

    private void validateMagicNumber(String fileName, String extension, byte[] fileBytes) {
        byte[][] signatures = MAGIC_SIGNATURES.get(extension);
        if (signatures == null) {
            // 未注册魔数的扩展名，跳过魔数校验
            return;
        }
        for (byte[] sig : signatures) {
            if (startsWith(fileBytes, sig)) {
                return; // 匹配成功
            }
        }
        throw new BizException(ErrorCodes.FILE_TYPE_MISMATCH,
            String.format("文件内容与扩展名不匹配：%s 的文件头签名不符合 .%s 格式", fileName, extension));
    }

    private boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    // ======== 病毒扫描（ClamAV） ========

    private final ClamAvVirusScanner clamAvVirusScanner;

    public FileSecurityValidator(ClamAvVirusScanner clamAvVirusScanner) {
        this.clamAvVirusScanner = clamAvVirusScanner;
    }

    /**
     * 病毒扫描（ClamAV clamd INSTREAM 协议）。
     *
     * <p>策略：染毒文件坚决拒绝；clamd 不可达/超时/超限时 fail-open 放行
     * （与限流层的 fail-open 约定一致），WARN 日志留痕供审计。</p>
     */
    private void virusScan(String fileName, byte[] fileBytes) {
        virusScan(fileName, new java.io.ByteArrayInputStream(fileBytes), fileBytes.length);
    }

    private void virusScan(String fileName, InputStream input, long fileSize) {
        ClamAvVirusScanner.ScanResult result = clamAvVirusScanner.scan(input, fileSize);
        if (!result.clean()) {
            log.warn("【ClamAV】检测到恶意文件，拒绝上传 | file={} | signature={}", fileName, result.signature());
            throw new BizException(ErrorCodes.FILE_TYPE_NOT_ALLOWED,
                "检测到恶意文件：" + result.signature());
        }
        if (result.reason() != null) {
            log.warn("【ClamAV】扫描跳过/失败 | file={} | reason={}", fileName, result.reason());
        } else {
            log.debug("【ClamAV】扫描通过 | file={} ({} bytes)", fileName, fileSize);
        }
    }
}
