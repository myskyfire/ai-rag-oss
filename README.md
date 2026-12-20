# 知源（AI-RAG）

<p align="center">一套可私有化部署的企业知识库与 RAG 平台。把文档放进来，像和人对话一样提问，答案会带上引用出处。</p>

[![License: Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
[![Java 21 / Spring Boot 4](https://img.shields.io/badge/Java%2021%20·%20Spring%20Boot%204-orange.svg)](ai-rag-service-java/pom.xml)
[![Vue 3 / Python 3.11](https://img.shields.io/badge/Vue%203%20·%20Python%203.11-42b883.svg)](ai-rag-web)
[![Docs](https://img.shields.io/badge/docs-read-2f80ed.svg)](docs/README.md)

<p align="center">
  <a href="#概览">概览</a> ·
  <a href="#界面速览">界面</a> ·
  <a href="#快速开始">快速开始</a> ·
  <a href="#功能一览">功能</a> ·
  <a href="#知识库内核">内核</a> ·
  <a href="#可替换的后端">后端</a> ·
  <a href="#设计取舍">设计取舍</a> ·
  <a href="#架构">架构</a> ·
  <a href="#能力边界">能力边界</a> ·
  <a href="#客户端与集成">集成</a> ·
  <a href="#文档">文档</a> ·
  <a href="#参与开发">开发</a>
</p>

## 概览

知源把团队散落的文档——PDF、Word、Excel、网页、图片——收进私有知识库，再用自然语言去查。它提供三种用法，共享同一套知识库和数据：

- **RAG 问答**：向量检索、关键词检索、知识图谱多路召回，重排序后交给大模型生成，答案逐句标注来自哪份文档的哪一段。
- **Agent 推理**：多步拆解问题，按需调用知识库检索、联网搜索和 MCP 工具，流式输出，记住多轮上下文。
- **知识库管理**：语义分块、FAQ、标签、文档审批、版本回溯；扫描件走 OCR，长文档保留上下文。

围绕这三种用法，还有一层工程能力：

- **权限与隔离**：个人空间私有；团队协作库按角色授权（拥有者 / 管理员 / 成员 / 只读），文档可设密级与审批；多团队、多租户严格隔离。
- **接入能力**：对外 HTTP API 和 MCP 协议，Cursor、Claude Desktop 或自研 Agent 可以直接查库；出站 Webhook、范围受限的 API Key、数据源连接器（飞书 / Confluence / URL 导入）。
- **运营与评测**：检索质量分析、评测数据集与门禁、任务失败重试与死信队列、操作审计、Langfuse 链路追踪。
- **可替换的存储**：对象存储支持 MinIO / RustFS / SeaweedFS，团队可配置自带 S3 凭据；向量库 Qdrant、关键词 OpenSearch、图谱 Neo4j 均为可选依赖。
- **便于二次开发**：配置、扩展点、侧载、改源码四级方式，越往后才需要动主线代码。

## 界面速览

几张真实运行界面，看看日常怎么用。

<table>
  <tr>
    <td width="50%" valign="top"><b>平台概览</b><br/><sub>注册用户、团队、模型、审计全平台一览</sub><br/><img src="docs/images/01-overview.png" alt="平台概览" width="100%"/></td>
    <td width="50%" valign="top"><b>知识库</b><br/><sub>建库、传文档、FAQ、标签，团队与个人空间隔离</sub><br/><img src="docs/images/02-kb-list.png" alt="知识库列表" width="100%"/></td>
  </tr>
  <tr>
    <td width="50%" valign="top"><b>知识库详情</b><br/><sub>概览、模型与检索、知识图谱、问答 Prompt、访问权限</sub><br/><img src="docs/images/03-kb-detail.png" alt="知识库详情" width="100%"/></td>
    <td width="50%" valign="top"><b>会话问答</b><br/><sub>带引用出处的回答，支持工具调用与流式输出</sub><br/><img src="docs/images/04-chat.png" alt="会话问答" width="100%"/></td>
  </tr>
  <tr>
    <td width="50%" valign="top"><b>检索分析</b><br/><sub>查询量、零结果率、平均耗时、召回来源分布</sub><br/><img src="docs/images/05-retrieval.png" alt="检索分析" width="100%"/></td>
    <td width="50%" valign="top"><b>模型配置</b><br/><sub>Embedding / Reranker / LLM / 多模态，注册自带 Key</sub><br/><img src="docs/images/06-models.png" alt="模型配置" width="100%"/></td>
  </tr>
  <tr>
    <td width="50%" valign="top"><b>评测数据集</b><br/><sub>基准集与候选池、评测任务、质量门禁</sub><br/><img src="docs/images/07-eval.png" alt="评测数据集" width="100%"/></td>
    <td width="50%" valign="top"><b>团队管理</b><br/><sub>成员邀请、角色、审批与存储，多租户隔离</sub><br/><img src="docs/images/08-team.png" alt="团队管理" width="100%"/></td>
  </tr>
</table>

## 快速开始

| 方式 | 适合 | 说明 |
|------|------|------|
| [Docker Compose](#用-docker-compose-启动) | 想最快跑起来 | 一个命令拉起全部依赖和服务 |
| [本地开发](#本地开发构建) | 要改代码 | 三个服务分别起，前端热更新 |
| [生产部署](docs/deployment-and-operations.md) | 上生产 | 环境配置、备份、运维约定 |

### 用 Docker Compose 启动

依赖 MySQL、Redis、对象存储、向量库、两个后端服务和一个前端，都编排在 Compose 里。

```bash
cp .env.example .env
# 编辑 .env，至少改掉 MYSQL_PASSWORD、MYSQL_ROOT_PASSWORD 和 S3 相关密钥
docker compose up -d
```

打开 `http://localhost:8081`，进「系统设置 → 模型管理」配好至少一个 Embedding 模型和一个 LLM（含 API Key），就可以建库传文档了。

| 服务 | 地址 |
|------|------|
| Web 控制台 | `http://localhost:8081` |
| Java API | `http://localhost:8080` |
| Python 服务 | `http://localhost:8000` |

```bash
docker compose ps       # 看各服务状态
docker compose logs -f  # 跟日志
docker compose down     # 停止（加 -v 会清数据卷，谨慎）
```

### 可选服务

默认不拉这些容器，按需用 profile 开启：

```bash
docker compose --profile graph up -d           # Neo4j 知识图谱
docker compose --profile observability up -d   # Langfuse 链路追踪
docker compose --profile websearch up -d       # SearXNG 联网搜索
docker compose --profile full up -d            # 全部
```

对象存储默认 MinIO，可换成 RustFS 或 SeaweedFS：改 `.env` 的 `S3_PROVIDER`，再叠加对应的 compose 文件，见[对象存储替换](docs/object-storage.md)。MQ、Vault 等也有独立 compose 文件，按需叠加。

### 本地开发构建

```bash
cd ai-rag-service-java && mvn -DskipTests install
cd ai-rag-service-python && python -m pytest tests -q
cd ai-rag-web && npm ci && npm run build
```

## 功能一览

| 领域 | 能力 |
|------|------|
| [文档解析](docs/configuration.md) | PDF / Word / PPT / Excel / HTML / Markdown / 图片 / 音频；扫描页 OCR 回填，PDF 表格结构化，可选 MinerU 增强版式与公式 |
| [检索](docs/api-fields-and-errors.md) | 向量 + 关键词混合召回、重排序、父子分块、知识图谱（GraphRAG）、检索路由与缓存 |
| [问答与 Agent](docs/external-api.md) | 引用溯源、置信度与拒答、多轮会话、多模态提问、工具调用、流式输出 |
| [知识库](docs/faq-guide.md) | FAQ、标签、文档密级与审批、目录树、切块编辑、结构化来源接入 |
| [权限与安全](docs/configuration.md) | 多租户隔离、四角色 RBAC、问答注入防护、密钥加密存储与轮换、操作审计 |
| [评测](docs/evaluation-guide.md) | 评测数据集、召回等指标、发布门禁、失败重试与死信队列 |
| [接入与集成](docs/mcp-api.md) | HTTP API、MCP Server、Webhook、API Key、数据源连接器、联网搜索 |
| [运维](docs/deployment-and-operations.md) | 链路追踪、任务队列看板、检索质量分析、动态配置、日志 |

## 知识库内核

上面一张表列的是"有什么"。这一节写"怎么做的"——检索和问答链路里真正决定答案质量的几个环节。这些地方最容易做成"能跑就行"的 demo，也最能看出一个知识库是不是真在真实文档上打磨过。

### 五路召回，不是只有向量

生产检索同时走五路，按权重融合：向量语义 0.50、BM25 关键词 0.35、标题 0.15、图谱实体锚定 0.10、标签 0.05。同一分块被多路命中额外加分（每多一路 +0.05）——这是"语义像但关键词不像"和"两边都强"之间的区分。

融合策略可切换：默认 **weighted**（各路分数 max-norm 归一化后加权求和），另有 **RRF**（Reciprocal Rank Fusion，只看排名不依赖分数尺度，k=60）。后者是给"多路分数不可比"准备的基线——不同召回源的原始分数量纲不一样，硬加权有时会失真。

每路召回都有独立的健康状态：连续失败 3 次打 ERROR 告警并标记降级，成功一次就重置。单路挂掉只跳过这一路，其余照常融合——一个向量库抖动不会让整个检索不可用。

> 说明：Python 侧的 `multi_recall_worker` 是**评测/调优实验场**，用来做参数搜索和召回方案对比（所以能切 RRF 做 A/B 基线），不接前端生产流量。生产检索的编排在 Java 的 `SearchDomainService`，两边的权重和融合口径刻意保持一致。

### 分块：先切对，再切干净

固定字数切块会把一个完整章节劈成两半。这里用 LLM 判断段落间的**语义边界**：每个候选边界带前后各 2 段上下文，批量送模型判定是否话题转换，置信度低于 0.5 的不认。

关键是降级做得厚：段落不足 3 段跳过 LLM、超短段落（<50 字）先合并、调用超时或异常时整批标记为非边界、置信度全低也算降级——任何一种情况都退回普通段落切分，不因为增强能力不可用就卡住入库。

切完还有一道**质量检查**：长度、空白比、是否完整句子、孤立表格行、Jaccard 重复、代码质量、语义连贯性，打分后决定去留。原则是只丢弃致命缺陷（空内容、重复），噪音和格式问题只警告不丢——避免"清洗太狠导致索引断档"。

### 引用能追到单元格

答案里的 `[S1]` `[S2]` 不是模型随口编的：`citationKey` 由服务端在组装上下文时分配，只有本次授权上下文里真实存在的键才标为有效。引用链接到具体的 item / chunk / 页码，表格场景还能到**单元格级**（如 `系统清单!B3`），由解析器在表格文本里埋点后提取。

每次问答落一条溯源记录，存 groundingStatus、引用覆盖率、证据内容指纹；还提供诊断快照的对比接口——同一问题改了 Prompt 或检索参数前后，可以把两次问答的诊断拉出来比。

有一句话写在代码注释里，值得原文放这：**引用存在表示答案与检索证据建立了链接，不表示事实已被语义验证。** 系统不假装自己做了事实核查。

### 答案可信度与拒答：把"没把握"说出来

检索侧有 grounding 状态和置信度衰减，答案生成侧也补了一个 0–1 的**证据支撑度**分数：top-1 命中分（0.5）+ top-N 平均分（0.3）+ 证据条数充分度（0.2）。第三维是为了防止"单条高分但孤立"虚高——命中数不够期望值时按比例扣。

拒答更直接：在检索完成、调 LLM **之前**做确定性判断，top-1 分数低于阈值（默认 0.3）直接拒答，不调用 LLM、不产生 token 成本。这补的是一个真实缺口——`refuseThreshold` 参数以前只在配置表里透传，主链路没人消费，只靠 Prompt 软引导"让模型自己看着办"。

两者都**默认关闭**，异常一律 fail-open，不改变既有行为。开启后分数和拒答决策随响应返回，前端展示时必须附上"这是证据支撑度、不是事实验证"的说明。 FAQ 有独立的阈值判定、只检索不回答的请求不走拒答——这些边界都写死了。

### 注入护栏：知道什么该拦，也知道什么不该拦

问答入口有注入护栏，只拦四类：提示词注入、越狱、系统提示词探测、指令泄露。每条正则都要求"动作意图"（忽略 / 输出 / 假装……），不是命中敏感词就拦——"解释忽略规则匹配的原理"这种技术讨论不该被误伤。

它和另一套面向 AI 助手的咨询护栏（14 条规则，管源码/凭据索取）是分开的。原因很实在：在知识库问答里，"密码策略""API Key 怎么配置"是合法查询，套用咨询通道的规则会大量误伤。命中后拒绝回答、不进检索和 LLM、记审计日志。默认启用。

### 缓存：怕的不是没命中，是缓存了不该缓存的

检索缓存默认关闭。带 filters / exclude / sortBy 的请求不缓存——组合爆炸、命中率低、还容易失效；声明式关系扩展启用时不缓存——结果依赖图库实时状态，跨库一致性没法用版本号表达。

判定逻辑单独抽成一个可单测的类，而不是散在主流程的 if 里。理由写在注释里：缓存最危险的失败不是"没命中"，而是"缓存了不该缓存的东西"。

### 查询改写为中文场景做了实事

进检索之前，查询会经过一轮规则化改写：简繁统一、中文数字归一化（"三"→"3"）、代词补全（"它是什么"→"它的具体信息"）、停用词移除。一期用规则不用 LLM，为的是轻量、可控、可解释——中文提问里这些噪声很常见，没必要为每个查询付一次大模型调用。

### 可替换的后端

| 组件 | 选项 |
|------|------|
| LLM / Embedding / Reranker | OpenAI 兼容接口，自行注册模型连接并填 Key；个人空间与团队各自隔离 |
| 向量数据库 | Qdrant |
| 关键词检索 | OpenSearch / Elasticsearch |
| 知识图谱 | Neo4j（可选 profile） |
| 对象存储 | MinIO / RustFS / SeaweedFS；团队级自带 S3 凭据 |
| 文档来源 | 本地上传、飞书 / Confluence / URL 导入、HTTP API 推送 |
| 联网搜索 | Bing / Google / DuckDuckGo / Tavily / 智谱 / SearXNG |
| 可观测 | Langfuse（可选 profile） |

## 设计取舍

下面这些不是功能清单，是做这个系统时真正纠结过、最后定了方向的地方。每条都写清了**为什么这么选**，以及**代价是什么**——有些决定是故意不做某些事。代码里能找到对应实现和测试。

### 越权检索：空列表是个陷阱

用户请求里带了几个 kbId，但一个都不在当前用户的可见白名单里。最直觉的返回是空列表 `[]`——**这是错的**。下游两路召回（Qdrant、OpenSearch）遇到空 kbIds 会跳过 `kb_id` 过滤条件，退化成"不限库全库检索"，等于把越权请求放行成检索所有文档。

所以这里返回哨兵 `-1`（雪花 ID 都是正数，永不命中任何库），让下游自然返回空结果。用户没指定 kbIds 时也不用空列表，而是用可见白名单填充。同一套口径覆盖管理员经应用范围收窄后的场景。这类边界有专门的测试类守着（`SearchPermissionFilterServiceTest`、`ApplicationScopeNarrowingTest`、`DualPrincipalIsolationTest`）。

**代价**：调用方必须老老实实用返回值覆盖请求原值，不能图省事直接传请求里的 kbIds。这是个约定，靠代码规范和 review 保证。

### 扫描件判定：看图片面积，不看字符数

判断一个 PDF 页是不是扫描件，常见做法是看 `extract_text()` 有没有内容。但现实里的扫描件往往带一层低质量 OCR 文字层，字符数不为零——只看字符数会把乱码当正文入库，污染检索。

这里的做法是用**页面被图片覆盖的面积占比**当主信号：原生数字页约 0.0–0.05，扫描页约 1.0，阈值 0.5，逐页独立判定，天然支持一份 PDF 里数字页和扫描页混排。文字层稀疏且有一定图片覆盖时作为次要信号。而且只有真正配了多模态 OCR 才会让这个信号生效，没配的部署行为完全不变。

**代价**：多一次 pdfplumber 的页面几何计算；OCR 本身依赖外部多模态模型，没配就走原来的文本提取。

### 模型测试连接：只探活，不跑推理

页面上的"测试连接"按钮，目的是确认**地址和 API Key 填对了没有**。一种做法是真发一条推理请求，但推理模型的 `max_tokens` 经常被思考过程吃光，返回空内容，明明配对了却报失败；不同模型类型的接口路径还不一样（embeddings / rerank / chat），一套测试代码很难通吃。

这里统一成 `GET {apiUrl}/models`（OpenAI 兼容服务的通用端点）：2xx 就是地址和 Key 有效，401/403 是 Key 错，其他 4xx 是路径问题，5xx 是服务不可达。用户只需把 base_url 配到 `/v1`，具体端点由 `ensure_model_endpoint` 按模型类型补齐，已配全的保持原样兼容历史配置。

**代价**：探活通过不代表模型一定能产出好结果，只说明"通了"。真正的效果验证交给评测体系，不混在连接测试里。

### Embedding 零向量：静默故障要喊出来

Embedding 服务异常时可能返回全零向量，不报错。零向量进向量库后检索结果会变得莫名其妙，但日志里一片正常，排查起来非常痛苦。这里专门检测零向量，按比例输出告警，提示检查 embedding 服务。

**代价**：只是告警不拦截——因为有些降级场景确实需要用零向量继续走流程，硬拦会把可用性换没。

### 额度：只卡中台真正买单的部分

平台管理员的限额做过多轮收敛，最后只保留团队存储额度（默认 10G，超额硬拦截）。库数、文档数、上传次数这些全部砍掉——中台管业务方建几个库、传几份文档没有意义。

模型额度采用混合口径：**团队自带 Key 的模型不计平台额度，只有 `source=trial` 的平台试用模型才计入**。中台只为试用池的 token 成本买单，团队用自己的 Key 是自己的事。限额模式分 WARN（只告警放行）和 ENFORCE（超限拒绝）两档，灰度期先开 WARN 观察，再切 ENFORCE。

**代价**：额度维度单一，看不到"团队调用了多少次"这类细粒度运营数据——这是刻意放弃的，不是遗漏。

### 动态配置：没有读取方的 key 一律不上页面

早期做过一个裸 key/value 的配置页面，结果是坑：没人说得清哪些 key 真的有人读，改了也不生效，而且写操作还受一个默认关闭的热更新总闸控制。

重做时定了口径：只登记**真正被业务代码读取、且走 `setSwitch`** 的项，没有读取方的 key 一律不列入，避免"改了也不生效"的假配置；写操作与热更新总闸解耦，开箱即用；按类型 + 范围校验，非法值直接拒绝，不写脏数据进 Redis。当前目录里只有 3 项（多模态问答的开关和大小上限），因为代码里真正支持热改的就这些。

**代价**：想加一个可配置项，必须有人在代码里真正读取它并注册元数据——不能纯靠页面配置变出功能来。这是有意的约束。

### Prompt：只做版本回滚，不做线上 A/B

问答 Prompt 按知识库绑定，支持建模板、写版本、激活到某个库、回退到上一版；模板变量是白名单（`query`、`contexts`、`graph_context`、`citation_instructions`、`locale`），含凭据的内容会被服务端拒绝。

**刻意没做 A/B 分流**。企业 RAG 问答答错要担责，容错低；而且线上 A/B 的前提是已经有完善的数据集评测，这个闭环没建起来之前做 A/B 是本末倒置。版本对比和评测可以先做，流量切分往后放。

**代价**：想对比两个 Prompt 的效果，得用评测数据集离线跑，不能在线上灰度——这在当前阶段是特性不是缺陷。

### 密钥：AES-GCM 信封加密，支持轮换

模型 Key、Webhook 签名密钥、外部 MCP 鉴权 header 这些凭据，落库前 AES-GCM 加密，以 `ENC:` 前缀标识；新格式是 `ENC:v2:{keyId}:{base64(iv+cipher)}` 信封，按 keyId 从密钥环取密钥，支持密钥轮换。明文不落库、不回显，页面展示的是脱敏值，留空表示沿用原密钥。

**代价**：多一层密钥环的管理和解密开销；密钥环本身的安全由部署环境承担（生产建议接 Vault，compose 里有独立文件）。

### 测试放在哪

157 个 Java 测试、56 个 Python 测试。权限隔离、越权哨兵、应用范围收窄、双主体隔离、MCP 失败关闭这些安全边界都有专门的测试类，不是靠人工点页面验证。

## 架构

![知源 AI-RAG 系统架构](docs/images/architecture.svg)

前端是 Vue 3 控制台；后端拆成两部分：Java 负责控制平面（鉴权、知识库、检索编排、评测、审计、对外 API），Python 负责数据平面（文档解析、分块、向量化、索引构建这类重 IO 的活）。两者通过内部 HTTP 通信，重任务走 MQ 异步回调。

| 目录 | 说明 |
|------|------|
| `ai-rag-service-java` | 控制平面，Spring Boot 4 / JDK 21，多模块 Maven（`common` / `dao` / `framework` / `service` / `web`） |
| `ai-rag-service-python` | 数据平面，FastAPI / Python 3.11+，文档解析与索引流水线 |
| `ai-rag-web` | Web 控制台，Vue 3 / Vite / Ant Design Vue |
| `docs` | 使用文档，从[这里](docs/README.md)开始 |
| `examples/extensions` | 扩展点样例（Java SPI / Python 解析器） |
| `deploy` | 部署辅助脚本 |

每个模块都支持可选依赖，不用图谱、不用观测时不必拉那些容器。

## 能力边界

一个项目擅长什么，往往由它明确不做什么决定。这里把边界写清楚，省得误用。

**专注的地方**

- **私有化部署的企业知识库**：权限、租户隔离、审批、审计、密钥管理这些是主线，不是附加项。个人空间与协作团队两套语义分得很清。
- **控制平面与数据平面分离**：Java 做编排和治理，Python 做重 IO 的解析与索引，重任务走 MQ 异步回调。这个划分让两边的扩展和排障都独立。
- **RAG 的确定性环节**：混合召回、重排、引用溯源、注入防护、零向量告警、越权哨兵——这些是"答案靠不靠谱"的地基，投入最多。
- **平台视角的运营**：中台给多个业务团队提供知识库服务，需要看得到用量、卡得住额度、隔离得开数据。

**明确不做或暂不做的**

- **向量库只支持 Qdrant**。没有做成"支持七八种向量库"的适配器货架。换库要改 `QdrantGateway`，这是有意的收敛——多后端抽象的成本会摊到每一个查询路径上，而多数部署根本用不上。
- **没有在线托管、桌面端、多语言 UI、官方 CLI**。这是一个自己部署自己维护的系统，不是 SaaS。界面目前只有中文。
- **没有知识库级 S3 隔离**。对象存储隔离做到团队级：每个团队可带自己的 S3 凭据，团队内多个库共享一套。做到库级更细，但凭据管理和路由复杂度会显著上升，收益对多数场景不成立。
- **图谱和联网搜索是可选增强，不是默认链路**。默认 RAG 是向量 + 关键词混合召回 + 重排，开箱就能用；图谱要额外起 Neo4j 并跑抽取，联网搜索要配 provider。不把它们塞进默认路径，是为了让"最小可用部署"足够轻。
- **不做 Prompt 线上 A/B、不做自动化的知识回流**。前者等评测闭环，后者涉及内容审批，当前只做人工审核入库。
- **不是通用 Agent 平台**。有 Agent 式多步问答和工具调用，但它是围绕"查知识库"设计的，不是拿来编排任意工作流。

一句话：这个系统为**中台式私有知识库服务**而生，不为"什么场景都要覆盖"而生。如果我们要的是全协议兼容、几十种数据源、多语言 SaaS，那不是同一类产品。

## 客户端与集成

| 入口 | 用途 |
|------|------|
| [Web 控制台](http://localhost:8081) | 建库、传文档、问答、团队管理、评测，日常都在界面里完成 |
| [HTTP API](docs/http-api.md) | 把检索和问答嵌进自己的系统，按 API Key 限制能力与知识库范围 |
| [MCP Server](docs/mcp-api.md) | 通过 Streamable HTTP 把知识库发布给 Cursor、Claude 等 MCP 客户端 |
| [Webhook](docs/external-api.md) | 入库成功 / 失败、审批通过、任务死信等事件推送到外部系统 |
| [数据源连接器](docs/prd-source-http.md) | 从飞书、Confluence、URL 或 HTTP 推送同步外部内容 |
| [联网搜索](docs/configuration.md) | Agent 在知识不足时联网补证据，搜索 provider 可插拔 |

## 文档

面向使用者的文档都在 [`docs/`](docs/README.md)，按场景找：

| 场景 | 文档 |
|------|------|
| 接入 | [对外 API 总览](docs/external-api.md) · [HTTP API](docs/http-api.md) · [MCP API](docs/mcp-api.md) · [MCP 客户端接入](docs/mcp-client-guide.md) |
| 部署运维 | [配置指南](docs/configuration.md) · [对象存储替换](docs/object-storage.md) · [环境配置与运维](docs/deployment-and-operations.md) |
| 功能 | [FAQ](docs/faq-guide.md) · [结构化来源接入](docs/prd-source-http.md) · [评测指南](docs/evaluation-guide.md) |
| 二次开发 | [扩展体系](docs/extension-guide.md) |
| 接口细节 | [字段字典与错误码](docs/api-fields-and-errors.md) |

设计决策与内部评审文档不随开源仓库发布，实现细节以源码为准。

## 参与开发

欢迎 Issue 和 PR。动手前先读 [CONTRIBUTING.md](CONTRIBUTING.md)，里面有分支约定、代码规范、二开扩展阶梯和敏感信息要求。

流程：Fork → 建分支 → 提交 → 本地自检 → 开 PR。提交信息用 Conventional Commits（`feat:` / `fix:` / `docs:` / `test:` / `refactor:`）。各服务目录下还有各自的规范文件。

<details>
<summary><b>提交前自检</b></summary>

<br/>

```bash
# Java
cd ai-rag-service-java && mvn test

# Python（conftest 已隔离中间件，无需真实依赖）
cd ai-rag-service-python && python -m pytest tests -q

# 前端
cd ai-rag-web && npm ci && npm run build
```

改代码时同步更新对应文档；涉及配置项的新增要走配置准入，不要留裸 key。

</details>

## 许可

[Apache License 2.0](LICENSE) · [NOTICE](NOTICE) · [安全政策](SECURITY.md) · [变更日志](CHANGELOG.md)
