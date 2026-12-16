package com.airag.infrastructure.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证 HutoolPythonHttpInvoker 改用 JDK HttpClient 后：
 * 1. JSON 契约与请求头保持不变；
 * 2. 多次调用复用同一 TCP 连接（长连接池生效），而非每次新建连接。
 */
class JdkHttpClientPythonInvokerTest {

    private HttpServer server;
    private int port;
    private final AtomicInteger requestCount = new AtomicInteger();
    private final Set<Integer> clientSourcePorts = ConcurrentHashMap.newKeySet();
    private volatile String lastContentType;
    private volatile String lastTraceId;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        port = server.getAddress().getPort();
        server.createContext("/internal/search/route", exchange -> {
            requestCount.incrementAndGet();
            clientSourcePorts.add(exchange.getRemoteAddress().getPort());
            lastContentType = exchange.getRequestHeaders().getFirst("Content-Type");
            lastTraceId = exchange.getRequestHeaders().getFirst("X-Trace-Id");
            byte[] body = "{\"route\":\"rag\",\"reason\":\"ok\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private String url() {
        return "http://127.0.0.1:" + port + "/internal/search/route";
    }

    @Test
    void shouldPreserveJsonContractAndHeaders() {
        HutoolPythonHttpInvoker invoker = new HutoolPythonHttpInvoker();

        Map<String, Object> response = invoker.postJson(
                url(), Map.of("query", "测试", "trace_id", "trace-123"), 3000);

        assertEquals("rag", response.get("route"));
        assertEquals("ok", response.get("reason"));
        assertTrue(lastContentType != null && lastContentType.startsWith("application/json"),
                "Content-Type 应保持 application/json，实际=" + lastContentType);
        assertNotNull(lastTraceId, "X-Trace-Id 头应继续透传");
    }

    @Test
    void shouldReuseTcpConnectionAcrossCalls() {
        HutoolPythonHttpInvoker invoker = new HutoolPythonHttpInvoker();

        for (int i = 0; i < 5; i++) {
            Map<String, Object> response = invoker.postJson(url(), Map.of("query", "q" + i), 3000);
            assertEquals("rag", response.get("route"));
        }

        assertEquals(5, requestCount.get());
        // 长连接池生效：5 次调用只建立 1 个 TCP 连接（V1 Hutool 每次新建会观察到 5 个）
        assertEquals(1, clientSourcePorts.size(),
                "期望单一 TCP 连接被复用，实际观察到 " + clientSourcePorts.size() + " 个客户端端口");
    }
}
