package com.airag.domain.item.service;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * ClamAV 病毒扫描客户端（clamd INSTREAM 协议，零依赖实现）。
 *
 * <p>协议说明（clamd 0.99+）：建立 TCP 连接后发送 {@code zINSTREAM\0}，
 * 随后按 [4 字节大端长度 + 数据块] 流式传输文件内容，
 * 以零长度块结束，读取应答行：
 * {@code stream: OK}（干净）或 {@code stream: <签名> FOUND}（染毒）。</p>
 *
 * <p>失败策略：clamd 不可达/超时/协议异常时按 {@code fail-open} 处理
 * （与检索限流的 fail-open 约定一致，扫描器故障不阻断上传），
 * 日志 WARN 留痕；染毒文件则坚决拒绝。</p>
 *
 * <p>设计依据：{@code RAG安全设计文档.md} 文件上传安全 — 病毒扫描层</p>
 */
@Component
public class ClamAvVirusScanner {

    private static final Logger log = LoggerFactory.getLogger(ClamAvVirusScanner.class);

    /** clamd 单块大小上限（官方推荐 64KB 以下，此处 32KB 保守取值）。 */
    private static final int CHUNK_SIZE = 32 * 1024;

    /** INSTREAM 应答最大读取长度。 */
    private static final int MAX_RESPONSE_LENGTH = 1024;

    @Value("${rag.security.file.clamav.host:127.0.0.1}")
    private String clamavHost;

    @Value("${rag.security.file.clamav.port:3310}")
    private int clamavPort;

    /** 连接/读写超时（毫秒），默认 10s。 */
    @Value("${rag.security.file.clamav.timeout-ms:10000}")
    private int timeoutMs;

    /** 超过该大小（字节）跳过扫描（默认 100MB，clamd 默认 StreamMaxLength 25MB 时会拒收更大文件）。 */
    @Value("${rag.security.file.clamav.max-scan-size:104857600}")
    private long maxScanSize;

    /**
     * 扫描结果。
     */
    public record ScanResult(boolean clean, String signature, String reason) {
        static ScanResult ok() { return new ScanResult(true, null, null); }
        static ScanResult infected(String signature) { return new ScanResult(false, signature, null); }
        static ScanResult skipped(String reason) { return new ScanResult(true, null, reason); }
        static ScanResult failed(String reason) { return new ScanResult(true, null, reason); }
    }

    /**
     * 扫描文件字节流。
     *
     * @return 扫描结果；染毒时 clean=false 且 signature 非空
     */
    public ScanResult scan(byte[] fileBytes) {
        if (fileBytes == null || fileBytes.length == 0) {
            return ScanResult.skipped("empty content");
        }
        if (fileBytes.length > maxScanSize) {
            log.warn("【ClamAV】文件超过扫描上限跳过 | size={} | limit={}", fileBytes.length, maxScanSize);
            return ScanResult.skipped("exceeds max-scan-size");
        }
        return scan(new java.io.ByteArrayInputStream(fileBytes), fileBytes.length);
    }

    /**
     * 流式扫描文件（大文件场景，不把整份文件读入堆）。
     * 调用方负责关闭入参流。
     */
    public ScanResult scan(InputStream input, long size) {
        if (input == null || size <= 0) {
            return ScanResult.skipped("empty content");
        }
        if (size > maxScanSize) {
            log.warn("【ClamAV】文件超过扫描上限跳过 | size={} | limit={}", size, maxScanSize);
            return ScanResult.skipped("exceeds max-scan-size");
        }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(clamavHost, clamavPort), timeoutMs);
            socket.setSoTimeout(timeoutMs);
            try (OutputStream out = socket.getOutputStream(); InputStream in = socket.getInputStream()) {
                // 握手：zINSTREAM\0
                out.write("zINSTREAM".getBytes(StandardCharsets.US_ASCII));
                out.write(0);
                out.flush();
                // 分块传输
                byte[] buffer = new byte[CHUNK_SIZE];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    if (read > 0) {
                        writeChunk(out, buffer, 0, read);
                    }
                }
                // 零长度块结束
                out.write(new byte[4]);
                out.flush();
                // 读取应答
                String response = readResponse(in);
                return interpret(response);
            }
        } catch (IOException | RuntimeException e) {
            // fail-open：扫描器故障不阻断上传，日志留痕
            log.warn("【ClamAV】扫描失败（fail-open 放行） | host={}:{} | error={}:{}",
                clamavHost, clamavPort, e.getClass().getSimpleName(), e.getMessage());
            return ScanResult.failed("clamd unreachable: " + e.getMessage());
        }
    }

    private static void writeChunk(OutputStream out, byte[] data, int offset, int len) throws IOException {
        byte[] header = new byte[4];
        header[0] = (byte) ((len >>> 24) & 0xFF);
        header[1] = (byte) ((len >>> 16) & 0xFF);
        header[2] = (byte) ((len >>> 8) & 0xFF);
        header[3] = (byte) (len & 0xFF);
        out.write(header);
        out.write(data, offset, len);
    }

    private static String readResponse(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int b;
        while (buffer.size() < MAX_RESPONSE_LENGTH && (b = in.read()) != -1) {
            if (b == '\0') {
                break;
            }
            buffer.write(b);
        }
        return buffer.toString(StandardCharsets.US_ASCII).trim();
    }

    private static ScanResult interpret(String response) {
        if (response.endsWith("OK")) {
            return ScanResult.ok();
        }
        if (response.endsWith("FOUND")) {
            // 应答形如 "stream: Eicar-Test-Signature FOUND"
            String signature = response.replace("stream:", "").replace("FOUND", "").trim();
            return ScanResult.infected(signature);
        }
        // "UNKNOWN COMMAND" / "INSTREAM size limit exceeded" 等错误应答
        log.warn("【ClamAV】clamd 返回错误应答（fail-open 放行） | response={}", response);
        return ScanResult.failed(response);
    }

    /** 供单测注入配置。 */
    void configure(String host, int port, int timeoutMs, long maxScanSize) {
        this.clamavHost = host;
        this.clamavPort = port;
        this.timeoutMs = timeoutMs;
        this.maxScanSize = maxScanSize;
    }

    /** 供单测覆盖超时等待语义。 */
    static void sleepQuietly(long millis) {
        try {
            TimeUnit.MILLISECONDS.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
