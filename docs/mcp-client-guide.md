# RAG平台 MCP 接入指南

**版本**: V2.0 | **日期**: 2026-08-07 | **配套文档**: [MCP API 参考](mcp-api.md)

> 代码校准日期：2026-12-29（工具清单、ResourceTemplate、能力位、参数与返回字段按当前工作区代码核对）。

---

## 1. 概述

RAG 平台通过 MCP 协议对外暴露 15 个工具，支持 Streamable HTTP 传输。接入方根据自己的 JDK 版本和框架选择合适的方案：

| 接入方条件 | 推荐方案 | 章节 | 需要写代码 |
|-----------|---------|------|-----------|
| JDK 17+ / Spring AI | Spring AI MCP Client | [§2](#2-方式一spring-ai-mcp-client推荐jdkh17) | 配置 + 几行 |
| JDK 8+ | Solon MCP Client | [§3.1](#31-solon-mcp-client推荐) | 几行 |
| JDK 8+ / 不想引三方框架 | HTTP 直调 (Hutool) | [§3.2](#32-http-直调备选) | 几十行 |
| 任何 AI 客户端 (Codex/Claude/Cursor/…) | 配置文件 | [§4](#4-方式三ai-客户端直连零代码) | **零代码** |

### 1.1 认证方式

RAG 平台支持两种身份场景，**所有接入方式通用**。

**场景一：同一套用户体系**

调用方与 RAG 平台共用用户库，无需额外传递身份，平台通过 Sa-Token 自动识别。

**场景二：不同用户体系（跨系统 Bearer 凭证）**

在 HTTP Header 中传递 Bearer 凭证，二选一：

```
Authorization: Bearer sk-rag-xxxxxxxx   # 团队级 API Key（推荐）
Authorization: Bearer <HS256 JWT>        # 或短效服务 JWT
```

| 凭证类型 | 说明 |
|---|---|
| `sk-rag-` API Key | 平台 API Key 管理页创建，绑定用户/团队/能力范围/知识库白名单，明文只回传一次 |
| HS256 JWT | 含 `systemId` / `externalUserId` / `internalUserId` 声明，`systemId` 命中白名单，服务端验签并校验时效 |

> 旧三段式简单 Token（`systemId:externalUserId:internalUserId`，如 `aiops:zhangsan:2`）及其兼容代码已彻底移除，不再接受。若检索命中为 0，可能是身份无权限或 systemId 未准入。

### 1.1a 必填请求头

所有 HTTP 请求必须携带：

| Header | 必填 | 说明 |
|---|---|---|
| `X-Trace-Id` | 建议 | 全链路追踪 ID，建议传入格式 `{服务名}-{时间戳}-{UUID前8位}`。未传时服务端自动生成 UUID |

各代码示例中 `.header("X-Trace-Id", traceId)` 即为该 Header 的传递方式。

### 1.2 可用工具

| 工具名 | 功能 | 必填参数 | 可选参数 |
|--------|------|---------|---------|
| `ragSearch` | 语义检索 | `query` | `kbIds`, `kbCodes`, `topK`, `searchMode`, `needRerank`, `vectorTopK`, `bm25TopK`, `titleTopK`, `vectorWeight`, `bm25Weight`, `titleWeight`, `rerankTopN`, `scoreThreshold`, `freshnessPreset`, `minFreshness`, `searchIntent`, `contextWindow`, `relationshipExpansion`, `filters`, `exclude`, `sortBy`, `returnFields`, `resultView`, `tags` |
| `ragAnswer` | **v2.0 开放** 基于 RAG 知识库问答 | `query` | `kbIds`, `topK`, `withReferences`, `searchOverrides`（可含 `relationshipExpansion`，默认关闭） |
| `ragGetItem` | 获取知识对象详情 | `itemId` | — |
| `ragGetItemChunks` | 获取知识对象分块列表 | `itemId` | — |
| `ragListKbs` | **v1.4 新增** 查询知识库列表 | — | `status`, `keyword`, `pageNo`, `pageSize` |
| `ragListFolderItems` | **v1.4 新增** 查询文件夹下子对象 | `kbId` | `kbCode`, `parentId`, `knowledgeType`, `pageNo`, `pageSize` |
| `ragCreateTextItem` | **v1.4 新增** 创建文本知识对象 | `kbId`, `itemTitle`, `knowledgeType`, `content` | `kbCode`, `parentId`, `tags`, `contentType`, `description`, `decayModel`, `decayHalfLifeDays`, `initialConfidence`, `staleThreshold` |
| `ragAsk` | **v1.8 新增** AI-to-AI 需求对齐（提交问题） | `question`, `questionType`, `callerSystem` | `priority`, `relatedDocuments`, `context`, `followUpTo` |
| `ragGetReply` | **v1.8 新增** AI-to-AI 需求对齐（查询回复） | `questionId` | — |
| `ragSystemHealth` | **v1.8 新增** 系统健康检查 | — | — |
| `ragListModels` | **v1.9 新增** 查询可用模型列表 | — | `modelType` |
| `ragGetModel` | **v1.9 新增** 获取默认模型配置 | `modelType` | — |
| `ragListTags` | **v2.1 新增** 发现知识库内标签及文档数 | — | `kbId`, `kbCode`, `keyword` |
| `ragGetItemProgress` | **v2.2 新增** 查询知识对象入库进度 | `itemId` | — |
| `ragGraphQuery` | 图谱分析查询（只读） | `query` | `kbId`, `sourceKind`, `analysisGoal`, `maxHops`, `nodeLimit`, `needEvidence`, `allowedRelations` |

---

## 2. 方式一：Spring AI MCP Client（推荐，JDK 17+）

Spring AI 内置 MCP Client，自动完成握手、工具发现、工具调用，接入方只需配置和注入。

### 2.1 添加依赖

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>org.springframework.ai</groupId>
            <artifactId>spring-ai-bom</artifactId>
            <version>1.1.7</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>org.springframework.ai</groupId>
        <artifactId>spring-ai-starter-mcp-client</artifactId>
    </dependency>
</dependencies>
```

### 2.2 配置连接

**场景一（同账户体系）**：

```yaml
spring:
  ai:
    mcp:
      client:
        type: STREAMABLE
        connections:
          rag:
            url: https://your-rag-platform.com/ai-rag-service-java/mcp
```

**场景二（跨账户体系）**：

```yaml
spring:
  ai:
    mcp:
      client:
        type: STREAMABLE
        connections:
          rag:
            url: https://your-rag-platform.com/ai-rag-service-java/mcp
            headers:
              Authorization: "Bearer sk-rag-xxxxxxxx"
```

### 2.3 ChatClient 自动调用

AI 模型根据用户问题**自动决定**何时调用 RAG 工具，无需手动判断：

```java
@RestController
public class RagController {

    private final ChatModel chatModel;
    private final List<ToolCallback> tools; // MCP 工具自动注入

    public RagController(ChatModel chatModel, List<ToolCallback> tools) {
        this.chatModel = chatModel;
        this.tools = tools;
    }

    @GetMapping("/ask")
    public String ask(@RequestParam String question) {
        return ChatClient.create(chatModel)
                .tools(tools)
                .prompt(question)
                .call()
                .content();
    }
}
```

运行效果：用户问"交换机升级失败怎么排查" → AI 自动调用 `ragSearch` → 基于返回片段生成回答。

### 2.4 手动调用指定工具

不需要 AI 自动决策时，按工具名直接调用：

```java
@RestController
public class RagController {

    private final ToolCallbackProvider toolCallbackProvider;

    @GetMapping("/search")
    public String search(@RequestParam String query) {
        for (ToolCallback cb : toolCallbackProvider.getToolCallbacks()) {
            if ("ragSearch".equals(cb.getToolDefinition().name())) {
                return cb.call("""
                    {"query": "%s", "topK": 10, "searchMode": "hybrid"}
                    """.formatted(query));
            }
        }
        return "tool not found";
    }
}
```

### 2.5 按需限制工具

只暴露部分工具给 AI：

```java
List<ToolCallback> searchOnly = tools.stream()
        .filter(t -> "ragSearch".equals(t.getToolDefinition().name()))
        .toList();

ChatClient.create(chatModel).tools(searchOnly).prompt(question).call().content();
```

### 2.6 调试

**查看已发现的工具**：添加一个 `CommandLineRunner` 在启动时打印：

```java
@Bean
public CommandLineRunner checkMcpTools(List<ToolCallback> tools) {
    return args -> {
        System.out.println("=== MCP 工具已加载 ===");
        for (ToolCallback tool : tools) {
            System.out.println("  - " + tool.getToolDefinition().name()
                    + ": " + tool.getToolDefinition().description());
        }
    };
}
```

启动后控制台输出：

```
=== MCP 工具已加载 ===
  - ragSearch: 在 RAG 知识库中执行语义检索，返回最相关的知识分块列表...
  - ragAnswer: 基于 RAG 知识库的问答，直接返回 AI 生成的答案...
  - ragGetItem: 按 ID 获取单个知识对象的详情（标题、类型、摘要等，不含分块内容）
  - ragGetItemChunks: 按 ID 获取知识对象的分块列表（含分块文本内容）
  - ragListKbs: 查询有权限的知识库列表...
  - ragListFolderItems: 查询指定知识库内某文件夹下的子对象列表...
  - ragCreateTextItem: 通过 API 推送文本内容创建知识对象...
  - ragAsk: 向 RAG 平台 Agent 提交一个问题...
  - ragGetReply: 查询 AI-to-AI 需求对齐问题的回复状态...
  - ragSystemHealth: RAG 系统健康检查...
  - ragListModels: 查询 RAG 平台可用的模型列表...
  - ragGetModel: 获取指定类型的默认模型配置...
  - ragListTags: 发现知识库内可用标签及文档数...
  - ragGetItemProgress: 查询知识对象的异步入库进度...
  - ragGraphQuery: 基于知识图谱做只读分析查询...
```

**查看协议层日志**：

```yaml
logging.level.org.springframework.ai.mcp: DEBUG
```

---

## 3. 方式二：JDK 8 / 低版本

Spring AI MCP Client 要求 JDK 17+。JDK 8 项目有两种选择。

### 3.1 Solon MCP Client（推荐）

[SolonMCP](https://github.com/opensolon/solon-ai) 字节码目标 JDK 8，兼容 JDK 8~24，可嵌入任何框架。

```xml
<dependency>
    <groupId>org.noear</groupId>
    <artifactId>solon-ai-mcp</artifactId>
    <version>3.3.12</version> <!-- 最新版见 Maven Central -->
</dependency>
```

#### 同账户体系

```java
import org.noear.solon.ai.mcp.client.McpClientProvider;
import org.noear.solon.ai.mcp.client.McpChannel;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class RagMcpClient {

    private final McpClientProvider clientProvider = McpClientProvider.builder()
            .channel(McpChannel.STREAMABLE)
            .url("https://your-rag-platform.com/ai-rag-service-java/mcp")
            .build();

    public String search(String query, int topK, String searchMode, List<String> kbCodes) {
        Map<String, Object> args = new HashMap<>();
        args.put("query", query);
        args.put("topK", topK);
        args.put("searchMode", searchMode != null ? searchMode : "hybrid");
        if (kbCodes != null && !kbCodes.isEmpty()) {
            args.put("kbCodes", kbCodes);
        }
        return clientProvider.callTool("ragSearch", args).getContent();
    }

    public String answer(String query, List<Long> kbIds, Integer topK, Boolean withReferences, Map<String, Object> searchOverrides) {
        Map<String, Object> args = new HashMap<>();
        args.put("query", query);
        if (kbIds != null && !kbIds.isEmpty()) {
            args.put("kbIds", kbIds);
        }
        if (topK != null) args.put("topK", topK);
        if (withReferences != null) args.put("withReferences", withReferences);
        if (searchOverrides != null) args.put("searchOverrides", searchOverrides);
        return clientProvider.callTool("ragAnswer", args).getContent();
    }

    public String listKbs(String status, String keyword, int pageNo, int pageSize) {
        Map<String, Object> args = new HashMap<>();
        args.put("pageNo", pageNo);
        args.put("pageSize", pageSize);
        if (status != null) args.put("status", status);
        if (keyword != null) args.put("keyword", keyword);
        return clientProvider.callTool("ragListKbs", args).getContent();
    }

    public String getItem(String itemId) {
        return clientProvider.callTool("ragGetItem", Map.of("itemId", itemId)).getContent();
    }

    public String getItemChunks(String itemId) {
        return clientProvider.callTool("ragGetItemChunks", Map.of("itemId", itemId)).getContent();
    }

    public String createTextItem(String kbId, String title, String knowledgeType,
                                  String content, List<String> tags) {
        Map<String, Object> args = new HashMap<>();
        args.put("kbId", kbId);
        args.put("itemTitle", title);
        args.put("knowledgeType", knowledgeType);
        args.put("content", content);
        if (tags != null) args.put("tags", tags);
        return clientProvider.callTool("ragCreateTextItem", args).getContent();
    }

    public String systemHealth() {
        return clientProvider.callTool("ragSystemHealth", Map.of()).getContent();
    }
}
```

使用：

```java
RagMcpClient client = new RagMcpClient();
String result = client.search("交换机升级失败怎么排查", 10, "hybrid");
```

#### 跨账户体系

```java
public class RagMcpClient {

    private final McpClientProvider clientProvider;

    public RagMcpClient(String mcpUrl, String token) {
        this.clientProvider = McpClientProvider.builder()
                .channel(McpChannel.STREAMABLE)
                .url(mcpUrl)
                .header("Authorization", "Bearer " + token)
                .build();
    }
    // search / answer / getItem / getItemChunks / listKbs / createTextItem / systemHealth 同上
}
```

使用：

```java
RagMcpClient client = new RagMcpClient(
        "https://your-rag-platform.com/ai-rag-service-java/mcp", "sk-rag-xxxxxxxx");
```

### 3.2 HTTP 直调（备选）

不引入任何 MCP 框架，用 Hutool 发 JSON-RPC 请求。

```xml
<dependency>
    <groupId>cn.hutool</groupId>
    <artifactId>hutool-all</artifactId>
    <version>5.8.25</version>
</dependency>
```

#### 同账户体系

```java
import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;

public class RagMcpClient {

    private final String mcpUrl;

    public RagMcpClient(String mcpUrl) {
        this.mcpUrl = mcpUrl;
    }

    public JSONObject search(String query, int topK, String searchMode, List<String> kbCodes) {
        // 1. 握手获取 sessionId
        JSONObject initResp = post("initialize", new JSONObject()
                .set("protocolVersion", "2025-03-26")
                .set("capabilities", new JSONObject().set("tools", new JSONObject()))
                .set("clientInfo", new JSONObject()
                        .set("name", "MyApp").set("version", "1.0")));
        String sessionId = initResp.getByPath("result.header.sessionId", String.class);

        // 2. 调用检索工具
        JSONObject arguments = new JSONObject()
                .set("query", query)
                .set("topK", topK)
                .set("searchMode", searchMode != null ? searchMode : "hybrid");
        if (kbCodes != null && !kbCodes.isEmpty()) {
            arguments.set("kbCodes", kbCodes);
        }
        JSONObject callResp = postWithSession("tools/call", new JSONObject()
                .set("name", "ragSearch")
                .set("arguments", arguments), sessionId);

        // 3. 解析结果
        JSONObject result = callResp.getJSONObject("result");
        String text = result.getJSONArray("content").getJSONObject(0).getStr("text");
        return JSONUtil.parseObj(text);
    }

    /** RAG 问答（v2.0） */
    public JSONObject answer(String query, List<Long> kbIds, Integer topK) {
        // ... 同上握手逻辑 ...
        JSONObject arguments = new JSONObject().set("query", query);
        if (kbIds != null && !kbIds.isEmpty()) arguments.set("kbIds", kbIds);
        if (topK != null) arguments.set("topK", topK);
        JSONObject callResp = postWithSession("tools/call", new JSONObject()
                .set("name", "ragAnswer").set("arguments", arguments), sessionId);
        String text = callResp.getJSONObject("result").getJSONArray("content").getJSONObject(0).getStr("text");
        return JSONUtil.parseObj(text);
    }

    /** 知识库列表（v1.4） */
    public JSONObject listKbs(String keyword, int pageNo, int pageSize) {
        // ... 同上握手逻辑 ...
        JSONObject arguments = new JSONObject()
                .set("pageNo", pageNo).set("pageSize", pageSize);
        if (keyword != null) arguments.set("keyword", keyword);
        JSONObject callResp = postWithSession("tools/call", new JSONObject()
                .set("name", "ragListKbs").set("arguments", arguments), sessionId);
        String text = callResp.getJSONObject("result").getJSONArray("content").getJSONObject(0).getStr("text");
        return JSONUtil.parseObj(text);
    }

    /** 系统健康检查（v1.8） */
    public JSONObject systemHealth() {
        // ... 同上握手逻辑 ...
        JSONObject callResp = postWithSession("tools/call", new JSONObject()
                .set("name", "ragSystemHealth").set("arguments", new JSONObject()), sessionId);
        String text = callResp.getJSONObject("result").getJSONArray("content").getJSONObject(0).getStr("text");
        return JSONUtil.parseObj(text);
    }

    private JSONObject post(String method, JSONObject params) {
        return postWithSession(method, params, null);
    }

    private JSONObject postWithSession(String method, JSONObject params, String sessionId) {
        JSONObject body = new JSONObject()
                .set("jsonrpc", "2.0")
                .set("id", System.currentTimeMillis())
                .set("method", method)
                .set("params", params);

        HttpRequest req = HttpRequest.post(mcpUrl)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .body(body.toString());
        if (sessionId != null) req.header("Mcp-Session-Id", sessionId);

        try (HttpResponse resp = req.execute()) {
            String bodyStr = resp.body();
            String json = bodyStr;
            if (bodyStr.contains("data:")) {
                int start = bodyStr.indexOf("data:") + 5;
                int end = bodyStr.indexOf("\n", start);
                json = end > 0 ? bodyStr.substring(start, end).trim() : bodyStr.substring(start).trim();
            }
            return JSONUtil.parseObj(json);
        }
    }
}
```

使用：

```java
RagMcpClient client = new RagMcpClient("https://your-rag-platform.com/ai-rag-service-java/mcp");
JSONObject result = client.search("交换机升级失败怎么排查", 10, "hybrid");
```

#### 跨账户体系

在上述 `RagMcpClient` 基础上增加构造参数和请求头：

```java
private final String token;

public RagMcpClient(String mcpUrl, String token) {
    this.mcpUrl = mcpUrl;
    this.token = token;
}
```

在 `postWithSession` 方法中增加：

```java
req.header("Authorization", "Bearer " + token);
```

---

## 4. 方式三：AI 客户端直连（零代码）

所有支持 MCP 的 AI 客户端都可以直接配置 RAG 的 Streamable HTTP 端点，无需代码。

### 4.1 通用配置

各客户端配置文件路径不同，但 MCP Server 配置语义一致：

| 客户端 | 配置文件 | 格式 |
|--------|---------|------|
| Codex CLI | `~/.codex/config.toml` | TOML |
| Claude Desktop (macOS) | `~/Library/Application Support/Claude/claude_desktop_config.json` | JSON |
| Claude Desktop (Win) | `%APPDATA%\Claude\claude_desktop_config.json` | JSON |
| Claude Code | `~/.claude/mcp.json` 或 `.mcp.json` | JSON |
| Cursor | `.cursor/mcp.json` | JSON |
| Windsurf | `~/.codeium/windsurf/mcp_config.json` | JSON |
| Cline (VS Code) | Settings → `cline.mcpServers` | JSON |
| Zed | `~/.config/zed/mcp.json` | JSON |

### 4.2 配置示例

**同账户体系（JSON 格式，Claude/Cursor/Cline 等）**：

```json
{
  "mcpServers": {
    "rag": {
      "url": "https://your-rag-platform.com/ai-rag-service-java/mcp"
    }
  }
}
```

**跨账户体系**：

```json
{
  "mcpServers": {
    "rag": {
      "url": "https://your-rag-platform.com/ai-rag-service-java/mcp",
      "headers": {
        "Authorization": "Bearer sk-rag-xxxxxxxx"
      }
    }
  }
}
```

**跨账户体系 + 环境变量（避免明文 Token）**：

```json
{
  "mcpServers": {
    "rag": {
      "url": "https://your-rag-platform.com/ai-rag-service-java/mcp",
      "headers": {
        "Authorization": "Bearer ${RAG_CROSS_SYSTEM_TOKEN}"
      }
    }
  }
}
```

```bash
export RAG_CROSS_SYSTEM_TOKEN="sk-rag-xxxxxxxx"
```

**TOML 格式（Codex CLI）**：

```toml
[mcp_servers.rag]
url = "https://your-rag-platform.com/ai-rag-service-java/mcp"

[mcp_servers.rag.http_headers]
Authorization = "Bearer sk-rag-xxxxxxxx"
```

> 也可用 `codex mcp add rag --url https://your-rag-platform.com/ai-rag-service-java/mcp` 一行命令完成。

---

## 5. 封装为 LLM Tool（按需）

如果你需要把 RAG 的 MCP 能力暴露给 **自己的 LLM Agent**（而非客户端直连），根据 Agent 框架选择封装方式。

### 5.1 是否需要封装？

| Agent 框架 | 是否需要封装 | 说明 |
|-----------|-------------|------|
| Spring AI MCP Client ([§2](#2-方式一spring-ai-mcp-client推荐jdkh17)) | **不需要** | 自动注入 ToolCallback |
| Solon AI ChatModel | **不需要** | `.defaultToolAdd()` 直接注入 |
| Spring AI（自定义 Agent） | 需要 | 走 `@Tool` 注解 |
| LangChain4j | 需要 | 走 `@Tool` 注解 |

### 5.2 Solon AI ChatModel（零封装）

如果使用 Solon AI 的 ChatModel：

```java
McpClientProvider clientProvider = McpClientProvider.builder()
        .channel(McpChannel.STREAMABLE)
        .url("https://your-rag-platform.com/ai-rag-service-java/mcp")
        .build();

ChatModel chatModel = ChatModel.of("http://127.0.0.1:11434/api/chat")
        .provider("ollama").model("qwen2.5:1.5b")
        .defaultToolAdd(clientProvider) // 直接注入
        .build();

String answer = chatModel.prompt("交换机升级失败怎么排查？").call().getMessage().getContent();
```

### 5.3 Spring AI @Tool 封装

适用于 JDK 17+ 的 Spring AI 项目（如果你不用 XML 配置方式，而是自己封装 Tool）：

```java
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.Map;

@Component
public class RagMcpTools {

    private final RagMcpClient client; // 实现见 §3.1

    @Tool(description = "在 RAG 知识库中执行语义检索，返回最相关的知识分块")
    public String ragSearch(
            @ToolParam(description = "检索问题或关键词") String query,
            @ToolParam(description = "返回条数上限，默认 10", required = false) Integer topK,
            @ToolParam(description = "检索模式：vector/keyword/title_tag/hybrid，默认 hybrid", required = false) String searchMode,
            @ToolParam(description = "知识库编码列表（优先于 kbIds）", required = false) List<String> kbCodes,
            @ToolParam(description = "检索意图预设：precise/overview/troubleshoot/quick_fact/balanced", required = false) String searchIntent) {
        return client.search(query, topK != null ? topK : 10,
                searchMode != null ? searchMode : "hybrid", kbCodes);
    }

    @Tool(description = "基于 RAG 知识库的问答，直接返回 AI 生成的答案")
    public String ragAnswer(
            @ToolParam(description = "用户问题") String query,
            @ToolParam(description = "限定知识库 ID 列表", required = false) List<Long> kbIds,
            @ToolParam(description = "返回条数上限，默认 10", required = false) Integer topK,
            @ToolParam(description = "是否附带引用来源", required = false) Boolean withReferences,
            @ToolParam(description = "检索参数覆写（可选），包含 searchMode/needRerank/vectorWeight 等", required = false) Map<String, Object> searchOverrides) {
        return client.answer(query, kbIds, topK, withReferences, searchOverrides);
    }

    @Tool(description = "按 ID 获取单个知识对象的详情")
    public String ragGetItem(@ToolParam(description = "知识对象 ID（Snowflake 19 位字符串）") String itemId) {
        return client.getItem(itemId);
    }

    @Tool(description = "按 ID 获取知识对象的分块列表")
    public String ragGetItemChunks(@ToolParam(description = "知识对象 ID（Snowflake 19 位字符串）") String itemId) {
        return client.getItemChunks(itemId);
    }

    @Tool(description = "查询有权限的知识库列表")
    public String ragListKbs(
            @ToolParam(description = "状态筛选：active/archived/disabled", required = false) String status,
            @ToolParam(description = "名称关键字", required = false) String keyword,
            @ToolParam(description = "页码，默认 1", required = false) Integer pageNo,
            @ToolParam(description = "每页条数，默认 20", required = false) Integer pageSize) {
        return client.listKbs(status, keyword, pageNo != null ? pageNo : 1, pageSize != null ? pageSize : 20);
    }

    @Tool(description = "查询指定知识库内某文件夹下的子对象列表")
    public String ragListFolderItems(
            @ToolParam(description = "知识库 ID（Snowflake 19 位字符串）") String kbId,
            @ToolParam(description = "知识库编码（优先于 kbId）", required = false) String kbCode,
            @ToolParam(description = "父文件夹 ID，0 或空表示根目录", required = false) String parentId,
            @ToolParam(description = "知识类型：document/faq/folder/image", required = false) String knowledgeType,
            @ToolParam(description = "页码，默认 1", required = false) Integer pageNo,
            @ToolParam(description = "每页条数，默认 20", required = false) Integer pageSize) {
        return client.listFolderItems(kbId, kbCode, parentId, knowledgeType,
                pageNo != null ? pageNo : 1, pageSize != null ? pageSize : 20);
    }

    @Tool(description = "通过 API 推送文本内容创建知识对象")
    public String ragCreateTextItem(
            @ToolParam(description = "目标知识库 ID（Snowflake 19 位字符串）") String kbId,
            @ToolParam(description = "知识库编码（优先于 kbId）", required = false) String kbCode,
            @ToolParam(description = "知识对象标题") String itemTitle,
            @ToolParam(description = "知识类型：document/faq；API 推送另接受 incident/case/ticket") String knowledgeType,
            @ToolParam(description = "文本内容") String content,
            @ToolParam(description = "标签列表", required = false) List<String> tags,
            @ToolParam(description = "内容类型：text/plain 或 text/markdown", required = false) String contentType) {
        return client.createTextItem(kbId, itemTitle, knowledgeType, content, tags);
    }

    @Tool(description = "RAG 系统健康检查")
    public String ragSystemHealth() {
        return client.systemHealth();
    }
}
```

### 5.4 LangChain4j @Tool 封装

适用于 LangChain4j Agent 项目（JDK 8+ 可用）：

```java
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.P;
import java.util.List;

public class RagTools {

    private final RagMcpClient client; // 实现见 §3.1 或 §3.2

    @Tool("在 RAG 知识库中执行语义检索，返回最相关的知识分块")
    public String ragSearch(
            @P("检索问题或关键词") String query,
            @P("返回条数上限，默认 10") Integer topK,
            @P("检索模式：vector/keyword/title_tag/hybrid，默认 hybrid") String searchMode,
            @P("知识库编码列表（优先于 kbIds）") List<String> kbCodes,
            @P("检索意图预设：precise/overview/troubleshoot/quick_fact/balanced") String searchIntent) {
        return client.search(query, topK != null ? topK : 10,
                searchMode != null ? searchMode : "hybrid", kbCodes);
    }

    @Tool("基于 RAG 知识库的问答，直接返回 AI 生成的答案")
    public String ragAnswer(
            @P("用户问题") String query,
            @P("限定知识库 ID 列表") List<Long> kbIds,
            @P("返回条数上限，默认 10") Integer topK) {
        return client.answer(query, kbIds, topK);
    }

    @Tool("按 ID 获取单个知识对象的详情")
    public String ragGetItem(@P("知识对象 ID（Snowflake 19 位字符串）") String itemId) {
        return client.getItem(itemId);
    }

    @Tool("按 ID 获取知识对象的分块列表")
    public String ragGetItemChunks(@P("知识对象 ID（Snowflake 19 位字符串）") String itemId) {
        return client.getItemChunks(itemId);
    }

    @Tool("查询有权限的知识库列表")
    public String ragListKbs(
            @P("状态筛选：active/archived/disabled") String status,
            @P("名称关键字") String keyword,
            @P("页码，默认 1") Integer pageNo,
            @P("每页条数，默认 20") Integer pageSize) {
        return client.listKbs(status, keyword, pageNo != null ? pageNo : 1, pageSize != null ? pageSize : 20);
    }

    @Tool("RAG 系统健康检查")
    public String ragSystemHealth() {
        return client.systemHealth();
    }
}
```

Agent 使用：

```java
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;

RagMcpClient ragClient = new RagMcpClient("https://your-rag-platform.com/ai-rag-service-java/mcp", "sk-rag-xxxxxxxx");
RagTools ragTools = new RagTools(ragClient);

Assistant assistant = AiServices.builder(Assistant.class)
        .chatLanguageModel(OpenAiChatModel.builder()
                .apiKey(System.getenv("OPENAI_API_KEY")).modelName("gpt-4o").build())
        .tools(ragTools)
        .chatMemory(MessageWindowChatMemory.withMaxMessages(10))
        .build();

String answer = assistant.chat("交换机升级失败怎么排查？");
```

---

## 附录：接入方式速查

| JDK | 框架/客户端 | 方案 | 代码量 |
|-----|-----------|------|--------|
| 无 | Codex CLI | TOML 一行配置 | 零 |
| 无 | Claude/Cursor/Cline 等 | JSON 一行配置 | 零 |
| 17+ | Spring AI | spring-ai-starter-mcp-client | 配置 + 几行 |
| 8+ | 任意 | Solon MCP Client | 几行 |
| 8+ | 任意（不引三方） | HTTP 直调 (Hutool) | 几十行 |
| 8+ | Solon AI ChatModel | Solon MCP + defaultToolAdd | 几行（零封装） |
| 8+ | LangChain4j | Solon MCP + @Tool 封装 | 几十行 |
