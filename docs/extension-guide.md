# 二开扩展体系设计（从轻到重的四级阶梯）

> 目标：让二次开发像 WeKnora 等成熟开源项目一样，按"改配置 → 实现扩展点 → 侧载 → 改源码"的顺序递增投入。
> 绝大多数定制应停在前两级，只有算法创新才需要改源码。
>
> 本文档描述的是**已落地机制**（2026-12-16 实现 P0），不是远景规划。每条结论均以源码为准。

---

## 1. 四级模型总览

| 级别 | 名称 | 二开者做什么 | 改主线代码？ | 重启？ | 项目现状 |
|---|---|---|---|---|---|
| L1 | 改配置 | 改 `.env` 或 Web 界面/DB | 否 | 环境变量需重启；UI 即时 | **成熟**：`.env` 100 变量统一入口 + UI 动态配置 |
| L2 | 实现扩展点 | 实现已有接口，放入工程或 jar/扩展目录 | 否 | 是 | **本次打通**：通用 `ExtensionRegistry` + Python 解析器动态发现 |
| L3 | 侧载 | 外部服务经标准协议（HTTP/MCP）接入 | 否 | 否 | **具备**：Python sidecar、OpenAI 兼容模型、MCP Server **+ MCP Client + 出站 Webhook** |
| L4 | 改源码 | fork 并修改核心 | 是 | 是 | 兜底，仅算法创新 |

**原则**：新增能力先问"能否停在上一层"，每往下一级都要有明确的"为什么停不住"的理由，并写进 PR 描述。

---

## 2. L1 —— 改配置（已成熟）

### 2.1 两类配置的分界

- **部署期静态配置 → `.env`**：连接串、密码、端口、外部模型端点、全局 `RAG_*` 开关。改完重启容器。
- **运行期动态配置 → Web 界面 / 数据库**：KB 开关、模型注册表、联网搜索引擎、用户权限、FAQ 词表、审批策略。界面保存即生效，可按租户隔离。

分界理由详见 `configuration.md`。**不要把运行期配置塞进 `.env`**：改了要重启、不能按租户隔离、和界面显示值对不上。

### 2.2 配置准入三件套（强制）

任何新增配置项，必须同时满足：

1. 代码中用环境变量占位符定义，默认值与现状一致：
   - Java：`@Value("${RAG_XXX:default}")` 或 `application.properties` 中 `rag.xxx=${RAG_XXX:default}`
   - Python：`os.getenv("RAG_XXX", default)`
2. `.env.example` 登记变量、用途、分组。
3. `configuration.md` 同步说明。

机制上，Java/Python 容器通过 `env_file: .env` 全量注入，新增变量无需改 `docker-compose.yml` 即可透传（已实测）。

---

## 3. L2 —— 实现扩展点（本次打通）

这是"开源能看"到"开源能二开"的分水岭。核心思路：**主线只定义接口和注册表，实现由外部提供，注册表自动发现**。

### 3.1 Java 通用扩展框架

两个类，位于 `com.airag.extension`：

```java
// 契约接口：所有扩展点实现给出唯一 type()
public interface ExtensionPoint {
    String type();
}

// 通用注册表：汇聚 Spring Bean + SPI 外部实现
public class ExtensionRegistry<T extends ExtensionPoint> {
    public ExtensionRegistry(Class<T> extensionType, Iterable<T> springBeans);
    public T get(String type);            // 大小写不敏感
    public Collection<String> types();
    public void register(T impl);         // 运行时注册（覆盖同名）
    public Map<String, String> describe(); // 诊断：type → 实现类+来源
}
```

**发现顺序与冲突策略**（源码 `ExtensionRegistry`）：
1. 先注册 Spring 容器里的 `@Component` Bean（来源标记 `spring`）；
2. 再用 `ServiceLoader.load()` 加载 classpath 上 SPI 声明的实现（来源标记 `spi`）；
3. 同名 `type` 冲突时**先注册者胜出**，外部 jar 不会意外覆盖内置行为，并打 WARN 日志；
4. 需要显式覆盖时调用 `register()`（后注册者胜出）。

**二开接入步骤（零改主线）**：

```java
// 1. 实现扩展点接口
public class MyProvider implements WebSearchProvider {
    public String type() { return "my-provider"; }
    // ...实现其余方法
}
```

方式 A——编译进工程：加 `@Component`，Spring 自动收集。
方式 B——打成独立 jar（推荐，主线零改动）：
- 打成 jar 放进 classpath（Docker 下挂载到容器并加进 `JAVA_OPTS` 的 `-cp`）；
- 在 jar 内 `META-INF/services/com.airag.application.chatbot.websearch.WebSearchProvider` 写入实现类的全限定名；
- 启动即被发现，`/web-search/providers` 下拉自动出现该引擎（无内置文案时用"外部扩展 Provider"兜底）。

**已接入的扩展点**：
| 扩展点接口 | 用途 | 注册表 |
|---|---|---|
| `WebSearchProvider extends ExtensionPoint` | 联网搜索引擎 | `WebSearchProviderRegistry`（已接入通用框架） |
| `VectorStore` | 向量检索底座 | 直接 Spring 注入单实现 |
| `LexicalStore` | 词法检索底座 | 直接 Spring 注入单实现 |
| `ObjectStorage` | 对象存储后端 | 直接 Spring 注入单实现 |

> `VectorStore`/`LexicalStore`/`ObjectStorage` 目前是"单实现替换"模式（换 bean 即换后端，见 `object-storage.md`），尚未接入多实现注册表。若未来需要"多后端并存按配置路由"，可按 `WebSearchProviderRegistry` 的方式接入 `ExtensionRegistry`。

### 3.2 Python 解析器动态发现

源码 `app/worker/ingest/parser_registry.py` 的 `ParserRegistry`：

- **编程式 API**：`register_parser(modes, parser, override=False)`，默认保护内置解析器不被覆盖。
- **目录自动发现**：构造时扫描 `extensions/parsers/`（可用环境变量 `RAG_PARSER_EXTENSIONS_DIR` 覆盖），加载其中的 `BaseParser` 子类。

**二开接入步骤（零改主线）**：在 `extensions/parsers/` 放一个 `.py` 文件：

```python
from app.worker.ingest.parser_registry import BaseParser

class MyFormatParser(BaseParser):
    SUPPORTED_MODES = ("myfmt", "mf")   # 声明支持的解析模式

    async def parse(self, raw_text: str) -> dict:
        return {"title": ..., "raw_text": ..., "sections": [...]}

    async def parse_bytes(self, raw_bytes: bytes, filename: str = "") -> dict:
        ...
```

启动后 `get_parser("myfmt")` 即返回该实例。单个扩展文件报错会被隔离（记日志、跳过），不影响主流程；目录不存在时静默跳过，开箱即用。

诊断：`supported_modes()` 列出所有模式，`extension_sources()` 标记来源（`builtin`/`extension`）。

### 3.3 可配置外部解析引擎（按文件类型外挂）

L2 的目录发现适合「用代码扩展新格式」；如果要把某个格式交给**独立部署的解析服务**
（MinerU、WeKnora 兼容的 docreader、自建深度解析），走环境变量配置即可，零改代码。

在 `.env` 配 `RAG_PARSER_ENGINES`（JSON，键是 parse_mode）：

```bash
RAG_PARSER_ENGINES={"pdf":{"url":"http://mineru:8000/api/v1/parse","api_key":"xxx","timeout":120,"label":"MinerU 版式解析"},"docx":{"url":"http://docreader:9000/parse","label":"深度解析","modes":["pptx"]}}
```

字段：

| 字段 | 必填 | 说明 |
|------|------|------|
| `url` | 是 | 完整 endpoint（含路径）；为空则该项忽略 |
| `api_key` | 否 | 作为 `Authorization: Bearer <key>` 发送 |
| `timeout` | 否 | 秒，默认 120 |
| `label` | 否 | 诊断展示名，默认取 URL 的 host |
| `modes` | 否 | 该服务支持的其他文件类型，一个服务可覆盖多种格式 |

外部服务契约：

- 请求：`POST {url}`，`multipart` 上传 `file`（文件内容），带 `file_name`、`parse_mode` 表单字段；
  配了 `api_key` 时带 `Authorization` 头。
- 响应：JSON 对象，正文取 `markdown` / `content` / `text` / `raw_text` 之一（兼容 `data` 嵌套），
  `tables` / `images` / `page_ranges` 原样透传。与内置 MinerU 客户端同一套适配逻辑。

**失败回退**：外部服务不可达、超时、非 200、返回体无正文，一律回退该格式的内置解析器，
不阻断入库。结果里带 `parse_engine`（实际引擎）与 `engine_fallback_reason`（回落原因），
日志同时记录。诊断用 `ParserRegistry.engine_status()`，可见每个 mode 的解析器来源、
引擎名、URL、超时与是否配置 Key（Key 本身不回显）。

**PDF 版面增强**（默认开启）：用 pypdfium2 做隐藏文本过滤
（render-mode 3 / 页外字形，防隐藏文本注入）与多栏阅读顺序（XY-cut 切列 + 字号标题识别），
`ENABLE_PDF_LAYOUT=false` 可显式关闭；异常或结果异常时自动回退原始文本。相关旋钮：
`RAG_PDF_FILTER_HIDDEN_TEXT`、`RAG_PDF_WORD_GAP_WIDTH_RATIO`、`RAG_PDF_MIN_HEADING_LINE_CHARS`。

另有一项独立于版面增强、默认开启的**乱码页过滤**：字体无 Unicode map 时抽出的是 private-use
码点（Unicode Co 区），embedding 会按多 token 计且检索永远匹配不到。借鉴 Onyx，按页统计
可见字符中 private-use 占比，超过 `RAG_PDF_PRIVATE_USE_MAX_RATIO`（默认 0.5）即丢弃该页正文，
走扫描页 OCR / 占位符链路。`RAG_PDF_DROP_UNMAPPED_GLYPH_TEXT=false` 可关闭。

> 实现位置：`app/worker/ingest/parser_engines.py`（外挂引擎）、`pdf_layout.py`（版面增强）。
> 设计取向：对齐 WeKnora 的「按文件类型选引擎 + 失败回退」，但不引入 gRPC / proto 重依赖，
> 走 HTTP 契约保持部署轻量。

---

## 4. L3 —— 侧载（已具备）

侧载指外部进程经标准协议接入，二开者不改本项目代码、也不往本项目工程加实现。

**已具备**：
- Python 服务本身是 sidecar，Java 经 HTTP 调用（`HutoolPythonHttpInvoker`）；
- LLM / Embedding / Rerank 走 OpenAI 兼容端点，模型注册表 DB 驱动，任意兼容服务可接入；
- MinerU / OCR / ASR 等解析能力走外部 HTTP；
- MCP Server（Spring AI，14 个工具，Streamable HTTP），外部 AI/Agent 可调本项目；
- **MCP Client**（本次新增）：本项目作为 MCP client 经 Streamable HTTP 挂载外部 MCP server 的工具，聚合进 Chatbot Agent；
- **出站 Webhook / 事件订阅**（本次新增）：把内部事件推给外部 HTTP 端点。

### 4.1 MCP Client（本项目作为客户端挂载外部工具）

- **归属模型**：**团队级配置**（与 `kb_data_source` 同源）。`external_mcp_server` 带 `team_id`，唯一键 `(team_id, server_id)`；各团队只维护自己的外部工具集，A 团队的工具绝不出现在 B 团队的会话里。这也是后续 Agent 能力沿用的归属粒度。
- **配置层**：DB 动态配置，团队视角「MCP 服务」页（`/mcp/list`）+ 管理端 `/rag/mcp-client` CRUD；接口不接收 teamId，一律从登录态取当前工作空间，团队 ADMIN+（owner/admin）可管。密钥列加密落库、不回显。
- **总开关**：`RAG_MCP_CLIENT_ENABLED`（默认 `false`，运维级）；关闭时零连接、零开销。
- **协议**：Streamable HTTP（`HttpClientStreamableHttpTransport` → `McpClient.sync` → `SyncMcpToolCallbackProvider`），复用 Spring AI 2.1.0 已有依赖，无新增 Maven 依赖。
- **接入点**：`ChatbotToolConfig.chatbotTools()` 返回自定义类型的 `ChatbotToolProvider`（**不是** Spring AI 的 `ToolCallbackProvider`，否则会被 MCP Server 自动聚合把内部工具暴露到 `/mcp`），其 `getToolCallbacks()` 从 `ChatbotTeamContext`（SSE 线程 ThreadLocal）读当前团队，`ExternalMcpClientManager.externalToolCallbacks(teamId)` 只返回该团队工具并合并本地 `@Tool`。控制器在 HTTP 线程取 teamId 显式传入推理线程（登录态不跨线程），工具在 `executeStream` 同步阶段固化成数组，避免异步链丢失上下文。
- **缓存隔离**：`ExternalMcpClientManager` 按 teamId 分桶（`TeamBucket`），连接与工具缓存、配置版本均按团队独立；A 团队改配置只触发 A 团队重连。teamId 为 null（旧 admin 身份）返回空工具集，不做全量聚合。
- **降级**：单个 server 连接失败只记状态并跳过，不影响其他 server 与主链路；开关/异常一律降级为空工具数组。
- **运维**：支持"重连"（强制刷新本团队）与"连接状态"；`rag.mcp.client.connect-timeout-ms` 控制连接超时。
- **迁移**：`V1.70.0__mcp_server_team_scope.sql`（表不存在则建带 team_id 的完整表，存在则幂等补列 + 唯一键改复合键）。

### 4.2 出站 Webhook / 事件订阅

- **事件类型**（白名单，防止拼错）：`item.ingested`、`item.failed`、`review.approved`、`task.dead_letter`。
- **触发点**（源码实证定位）：`KnowledgeItemTaskCallbackUseCase.accept`（入库成功/失败）、`LifecycleReviewService.transition`（审批发布）、`TaskDeadLetterScheduler.sweepDeadLetters`（死信写入）。业务节点只依赖 `WebhookEventPublisher.publish()` 门面。
- **旁路保证**：发布门面在总开关关闭或任何异常时静默降级，绝不把 Webhook 故障传导给入库/审核/任务主链路；真正 HTTP 推送在 `@EventListener` 内异步执行（daemon 线程池）。
- **配置层**：DB 动态配置（`webhook_subscription` 表），管理端 `/rag/webhook` CRUD；`event_types` 支持逗号分隔与 `*` 通配；HMAC-SHA256 签名密钥加密落库、不回显。
- **投递**：指数退避重试（次数钳制 [1,10]），失败落 `webhook_delivery_dead_letter` 死信表；管理端提供"测试投递"（按订阅 id 精确投递，不广播）与死信查询。
- **总开关**：`RAG_WEBHOOK_ENABLED`（默认 `false`）。

这两项补上后，外部能力可通过标准协议双向"接进来 / 推出去"，二开方连 jar 都不用打。

---

## 5. L4 —— 改源码（最后手段）

只应用于：核心检索算法创新、模型架构调整、无法抽象的流程改造。

fork 源码的代价是升级困难（每次上游更新都要 merge）。因此前面三级越完善，落到 L4 的需求越少。这也是本项目持续把"硬编码注册表/逻辑"改造成"扩展点/配置"的长期方向。

---

## 6. 决策清单（新增能力时自检）

1. 能否用现有 `.env` 变量或 UI 配置实现？（→ L1）
2. 是否需要新逻辑？能否实现已有扩展点接口（Java `ExtensionPoint` / Python `BaseParser`）？（→ L2）
3. 能否做成独立服务经 HTTP/MCP 接入？（→ L3）
4. 以上都不行，才改源码，并在 PR 写明理由。（→ L4）

---

## 7. 本次改动文件清单

**Java**
- 新增 `com/airag/extension/ExtensionPoint.java`
- 新增 `com/airag/extension/ExtensionRegistry.java`
- 改 `WebSearchProvider.java`（继承 `ExtensionPoint`）
- 改 `WebSearchProviderRegistry.java`（委托通用注册表，动态生成下拉）
- 新增测试 `ExtensionRegistryTest.java` + `fixture/*` + `META-INF/services/` 声明

**Python**
- 改 `app/worker/ingest/parser_registry.py`（`register_parser` + 目录发现）
- 新增测试 `tests/test_parser_extension.py`

**文档**
- 新增本文档
- 改 `CONTRIBUTING.md`（二开扩展阶梯 + 配置准入三件套）

### 第一轮（L2 扩展点，提交 a3e2a93）

**Java**
- 新增 `com/airag/extension/ExtensionPoint.java`
- 新增 `com/airag/extension/ExtensionRegistry.java`
- 改 `WebSearchProvider.java`（继承 `ExtensionPoint`）
- 改 `WebSearchProviderRegistry.java`（委托通用注册表，动态生成下拉）
- 新增测试 `ExtensionRegistryTest.java` + `fixture/*` + `META-INF/services/` 声明

**Python**
- 改 `app/worker/ingest/parser_registry.py`（`register_parser` + 目录发现）
- 新增测试 `tests/test_parser_extension.py`

**文档**：新增本文档；改 `CONTRIBUTING.md`（二开扩展阶梯 + 配置准入三件套）。

**验证**：Java `ExtensionRegistryTest` + `WebSearchProviderTest` 全绿；Python `test_parser_extension` + `test_parser_registry` 共 23 例全绿。

### 第二轮（L3 侧载：MCP Client + Webhook）

**MCP Client**
- 新增 `dao`：`ExternalMcpServerEntity` / `Mapper` / `Repository`；迁移 `V1.59.0__add_external_mcp_server.sql`
- 新增 `application/mcp/client`：`ExternalMcpClientManager`（连接缓存/聚合/降级）、`ExternalMcpServerService`（CRUD/密钥加密/定义解析）、`ExternalMcpServerVO`
- 新增 `controller/ExternalMcpClientController`（CRUD/重连/列工具）
- 改 `ChatbotToolConfig`：以 `ToolCallbackProvider.from(...)` + lambda 延迟合并外部工具
- 新增测试 `ExternalMcpClientManagerTest`

**Webhook**
- 新增 `dao`：`WebhookSubscriptionEntity` / `Mapper` / `Repository`、`WebhookDeadLetterEntity` / `Mapper` / `Repository`；迁移 `V1.60.0__add_webhook.sql`
- 新增 `application/webhook`：`WebhookEvent`（事件常量）、`WebhookEventPublisher`（发布门面）、`WebhookSubscriptionService`（CRUD/事件匹配/白名单）、`WebhookSubscriptionVO`、`WebhookDeliveryListener`（异步投递/HMAC 签名/指数退避/死信）
- 新增 `controller/WebhookController`（订阅 CRUD/测试投递/死信查询）
- 改三个业务节点接入事件：`KnowledgeItemTaskCallbackUseCase`、`LifecycleReviewService`、`TaskDeadLetterScheduler`
- 新增测试 `WebhookSubscriptionServiceTest`（12 例）

**配置**：`.env.example` 新增 ⑭⑮ 两组（`RAG_MCP_CLIENT_*`、`RAG_WEBHOOK_*`）；`application.properties` 新增对应占位符。

**验证**：全量 `mvn -DskipTests install` 通过；`WebhookSubscriptionServiceTest`（12 例）、`ExternalMcpClientManagerTest`（3 例）、`LifecycleReviewServiceTest`、`KnowledgeItemTaskCallbackUseCaseTest` 全绿。

**修复记录**：单测暴露并修复 `WebhookSubscriptionService` 重试次数只钳下限未钳上限的缺陷——现统一 `clampAttempts()` 钳制到 [1,10]，防止 DB 异常值导致超额重试。
