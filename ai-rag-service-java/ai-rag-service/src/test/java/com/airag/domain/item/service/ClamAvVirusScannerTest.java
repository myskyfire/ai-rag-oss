package com.airag.domain.item.service;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ClamAvVirusScanner 单元测试：用本地假 clamd 服务验证 INSTREAM 协议交互。
 */
class ClamAvVirusScannerTest {

    /** 模拟 clamd：读取 INSTREAM 数据并按预设应答回复。 */
    private static final class FakeClamd implements AutoCloseable {
        private final ServerSocket serverSocket;
        private final AtomicReference<byte[]> received = new AtomicReference<>(new byte[0]);
        private final String response;

        private volatile IOException failure;

        FakeClamd(String response) throws IOException {
            this.serverSocket = new ServerSocket(0);
            this.response = response;
            Thread acceptor = new Thread(() -> {
                try (Socket socket = serverSocket.accept()) {
                    DataInputStream in = new DataInputStream(socket.getInputStream());
                    // 读握手 "zINSTREAM\0"
                    byte[] handshake = new byte[10];
                    in.readFully(handshake);
                    assertEquals("zINSTREAM", new String(handshake, 0, 9, StandardCharsets.US_ASCII));
                    // 读分块
                    java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
                    while (true) {
                        int len = in.readInt();
                        if (len == 0) {
                            break;
                        }
                        byte[] chunk = new byte[len];
                        in.readFully(chunk);
                        buffer.write(chunk);
                    }
                    received.set(buffer.toByteArray());
                    // 回应答 + \0
                    OutputStream out = socket.getOutputStream();
                    out.write((response + "\0").getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                } catch (IOException e) {
                    failure = e;
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();
        }

        int port() {
            return serverSocket.getLocalPort();
        }

        byte[] received() {
            return received.get();
        }

        @Override
        public void close() throws IOException {
            serverSocket.close();
        }
    }

    private ClamAvVirusScanner scanner() {
        ClamAvVirusScanner scanner = new ClamAvVirusScanner();
        // 默认配置即可，port 由各用例覆盖
        return scanner;
    }

    @Test
    void 干净文件应返回clean() throws Exception {
        try (FakeClamd clamd = new FakeClamd("stream: OK")) {
            ClamAvVirusScanner scanner = scanner();
            scanner.configure("127.0.0.1", clamd.port(), 5000, 104857600);
            byte[] payload = "hello clean file".getBytes(StandardCharsets.UTF_8);

            ClamAvVirusScanner.ScanResult result = scanner.scan(payload);

            assertTrue(result.clean());
            assertEquals(payload.length, clamd.received().length, "INSTREAM 应完整收到文件内容");
            assertEquals("hello clean file", new String(clamd.received(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void 染毒文件应返回infected与签名() throws Exception {
        try (FakeClamd clamd = new FakeClamd("stream: Eicar-Test-Signature FOUND")) {
            ClamAvVirusScanner scanner = scanner();
            scanner.configure("127.0.0.1", clamd.port(), 5000, 104857600);

            ClamAvVirusScanner.ScanResult result = scanner.scan(new byte[]{1, 2, 3});

            assertFalse(result.clean());
            assertEquals("Eicar-Test-Signature", result.signature());
        }
    }

    @Test
    void 超大文件应跳过扫描() {
        ClamAvVirusScanner scanner = scanner();
        scanner.configure("127.0.0.1", 3310, 100, 10); // max-scan-size=10 字节

        ClamAvVirusScanner.ScanResult result = scanner.scan(new byte[100]);

        assertTrue(result.clean());
        assertNotNull(result.reason());
        assertTrue(result.reason().contains("max-scan-size"));
    }

    @Test
    void clamd不可达时应failOpen放行() {
        ClamAvVirusScanner scanner = scanner();
        // 1 是保留端口，本地基本无服务监听
        scanner.configure("127.0.0.1", 1, 500, 104857600);

        ClamAvVirusScanner.ScanResult result = scanner.scan(new byte[]{1, 2, 3});

        assertTrue(result.clean(), "clamd 不可达时 fail-open 应放行");
        assertNotNull(result.reason());
    }

    @Test
    void 错误应答应failOpen并留痕原因() throws Exception {
        try (FakeClamd clamd = new FakeClamd("UNKNOWN COMMAND")) {
            ClamAvVirusScanner scanner = scanner();
            scanner.configure("127.0.0.1", clamd.port(), 5000, 104857600);

            ClamAvVirusScanner.ScanResult result = scanner.scan(new byte[]{1});

            assertTrue(result.clean());
            assertEquals("UNKNOWN COMMAND", result.reason());
        }
    }
}
