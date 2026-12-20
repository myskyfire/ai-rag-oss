<h1 align="center">知源（AI-RAG）</h1>

<p align="center">可私有化部署的企业知识库与 RAG 平台。支持文档导入、检索问答、Agent 工具调用和团队管理。</p>

<p align="center">
  <a href="LICENSE"><img alt="License: Apache 2.0" src="https://img.shields.io/badge/license-Apache%202.0-blue.svg"></a>
  <a href="ai-rag-service-java/pom.xml"><img alt="Java 21 / Spring Boot 4" src="https://img.shields.io/badge/Java%2021%20·%20Spring%20Boot%204-orange.svg"></a>
  <a href="ai-rag-web"><img alt="Vue 3 / Python 3.11" src="https://img.shields.io/badge/Vue%203%20·%20Python%203.11-42b883.svg"></a>
  <a href="docs/README.md"><img alt="Docs" src="https://img.shields.io/badge/docs-read-2f80ed.svg"></a>
</p>

<p align="center">
  <a href="#概览">概览</a> ·
  <a href="#界面截图">界面</a> ·
  <a href="#快速开始">快速开始</a> ·
  <a href="#功能">功能</a> ·
  <a href="#企业级能力">企业级</a> ·
  <a href="#能力对比">对比</a> ·
  <a href="#检索与问答实现">实现</a> ·
  <a href="#可替换的后端">后端</a> ·
  <a href="#架构">架构</a> ·
  <a href="#客户端与集成">集成</a> ·
  <a href="#文档">文档</a> ·
  <a href="#参与开发">开发</a>
</p>

## 概览

知源支持 PDF、Word、Excel、网页、图片等文档导入，提供三种使用方式，共享同一套知识库和权限体系：

- **RAG 问答**：五路召回与重排序，按查询分档处理简单、否定、多跳和专家追链问题；支持 Graph RAG 与知识新鲜度衰减，答案标注引用的文档和段落。
- **Agent 推理**：多步拆解问题，调用知识库检索、联网搜索和 MCP 工具，流式输出，保留多轮上下文。
- **知识库管理**：语义分块、FAQ、标签、文档审批、版本回溯；扫描件走 OCR，长文档保留上下文。

平台还包含以下工程能力：

- 个人空间私有；团队协作库按角色授权（拥有者 / 管理员 / 成员 / 只读），文档支持 ACL、密级与审批；多团队、多租户隔离。
- 对外 HTTP API 和 MCP Server，Cursor、Claude Desktop 或自研 Agent 可以查库；另支持 Webhook、范围受限的 API Key、数据源连接器（飞书 / Confluence / Jira / URL 导入）。
- 检索质量分析、评测数据集与门禁、任务失败重试与死信队列、操作审计、Langfuse 链路追踪。
- 对象存储支持 MinIO / RustFS / SeaweedFS，团队可配置自带 S3 凭据；向量库 Qdrant、关键词检索 OpenSearch、图谱 Neo4j 均为可选依赖。
- 配置、扩展点、侧载、改源码四级扩展方式，越往后才需要修改主线代码。

## 界面截图

<table>
  <tr>
    <td width="50%" valign="top"><b>平台概览</b><br/><sub>用户、团队、模型、审计</sub><br/><img src="docs/images/01-overview.png" alt="平台概览" width="100%"/></td>
    <td width="50%" valign="top"><b>知识库列表</b><br/><sub>建库、导入、FAQ、标签</sub><br/><img src="docs/images/02-kb-list.png" alt="知识库列表" width="100%"/></td>
  </tr>
  <tr>
    <td width="50%" valign="top"><b>知识库详情</b><br/><sub>模型与检索、知识图谱、问答 Prompt、访问权限</sub><br/><img src="docs/images/03-kb-detail.png" alt="知识库详情" width="100%"/></td>
    <td width="50%" valign="top"><b>会话问答</b><br/><sub>带引用的回答、工具调用、流式输出</sub><br/><img src="docs/images/04-chat.png" alt="会话问答" width="100%"/></td>
  </tr>
  <tr>
    <td width="50%" valign="top"><b>检索分析</b><br/><sub>查询量、零结果率、平均耗时、召回来源</sub><br/><img src="docs/images/05-retrieval.png" alt="检索分析" width="100%"/></td>
    <td width="50%" valign="top"><b>模型配置</b><br/><sub>Embedding / Reranker / LLM / 多模态，注册自带 Key</sub><br/><img src="docs/images/06-models.png" alt="模型配置" width="100%"/></td>
  </tr>
  <tr>
    <td width="50%" valign="top"><b>评测数据集</b><br/><sub>基准集与候选池、评测任务、质量门禁</sub><br/><img src="docs/images/07-eval.png" alt="评测数据集" width="100%"/></td>
    <td width="50%" valign="top"><b>团队管理</b><br/><sub>成员、角色、审批、存储，租户隔离</sub><br/><img src="docs/images/08-team.png" alt="团队管理" width="100%"/></td>
  </tr>
</table>

## 快速开始

| 方式 | 说明 |
|------|------|
| [Docker Compose](#用-docker-compose-启动) | 一条命令启动依赖和三个服务 |
| [本地开发](#本地开发构建) | 三个服务分别启动，前端热更新 |
| [生产部署](docs/deployment-and-operations.md) | 环境配置、备份和运维约定 |

### 用 Docker Compose 启动

依赖 MySQL、Redis、对象存储和向量库，以及两个后端服务和一个前端，都编排在 Compose 里。

```bash
cp .env.example .env
# 编辑 .env，至少修改 MYSQL_PASSWORD、MYSQL_ROOT_PASSWORD 和 S3 相关密钥
docker compose up -d
```

打开 `http://localhost:8081`，在「系统设置 → 模型管理」配置至少一个 Embedding 模型和一个 LLM（含 API Key），然后建库导入文档。

| 服务 | 地址 |
|------|------|
| Web 控制台 | `http://localhost:8081` |
| Java API | `http://localhost:8080` |
| Python 服务 | `http://localhost:8000` |

```bash
docker compose ps       # 查看服务状态
docker compose logs -f  # 查看日志
docker compose down     # 停止服务；加 -v 会清除数据卷
```

### 可选服务

默认不启动以下组件，按需用 profile 开启：

```bash
docker compose --profile graph up -d           # Neo4j 知识图谱
docker compose --profile observability up -d   # Langfuse 链路追踪
docker compose --profile websearch up -d       # SearXNG 联网搜索
docker compose --profile full up -d            # 全部
```

对象存储默认 MinIO，可换成 RustFS 或 SeaweedFS：修改 `.env` 的 `S3_PROVIDER`，再叠加对应 compose 文件，见[对象存储替换](docs/object-storage.md)。MQ、Vault 也有独立 compose 文件，按需叠加。

### 本地开发构建

```bash
cd ai-rag-service-java && mvn -DskipTests install
cd ai-rag-service-python && python -m pytest tests -q
cd ai-rag-web && npm ci && npm run build
```

## 功能

| 领域 | 能力 |
|------|------|
| [文档解析](docs/configuration.md) | 44 种格式，覆盖 PDF / Word / PPT / Excel / HTML / Markdown / EPUB / ODF / RTF / XMind / 图片 / 音频及 Office 宏格式；扫描页 OCR 回填，PDF 表格结构化，CSV 结构化与单元格级引用；HTML / EPUB / MHTML 保留标题、表格与列表结构，EPUB 内嵌图片入图库。可按文件类型挂外部 HTTP 解析引擎（MinerU / WeKnora 兼容服务 / 自建），失败回退内置；PDF 可选版面增强（隐藏文本过滤防注入、多栏阅读顺序、标题识别）。格式清单与 WeKnora 对齐，长尾格式走标准库解析 |
| [检索](docs/api-fields-and-errors.md) | 五路召回 + 重排序、查询分档路由、Agentic 多跳与专家模式证据追链、Graph RAG、知识新鲜度衰减、Corrective RAG、父子分块与上下文扩展、检索缓存 |
| [问答与 Agent](docs/external-api.md) | 引用溯源、置信度与拒答、多轮会话、多模态提问、工具调用、流式输出 |
| [知识库](docs/faq-guide.md) | FAQ、标签、文档 ACL、密级与审批、目录树、切块编辑、结构化来源接入 |
| [权限与安全](docs/configuration.md) | 多租户隔离、四角色 RBAC、问答注入防护、密钥加密存储与轮换、操作审计 |
| [评测](docs/evaluation-guide.md) | 评测数据集、召回等指标、发布门禁、失败重试与死信队列 |
| [接入与集成](docs/mcp-api.md) | HTTP API、MCP Server、Webhook、API Key、数据源连接器、联网搜索 |
| [运维](docs/deployment-and-operations.md) | 链路追踪、任务队列看板、检索质量分析、动态配置、日志 |

## 企业级能力

知源面向私有化部署和多团队共用设计。租户、权限、安全、审计、质量与运维不是外挂模块，而是贯穿检索、问答和写入主链路的同一套机制。

### 租户与隔离

| 维度 | 实现 |
|------|------|
| 三级空间 | 个人空间私有；团队库按角色协作；平台侧统一管理用户、团队、模型与审计。个人空间不可邀请成员，团队库必须归属真实团队。 |
| 多租户隔离 | 数据、模型 Key、存储、检索范围按租户和团队边界隔离；身份以服务端会话为准，不信任请求里自报的团队 ID。 |
| 存储隔离 | 团队可配置自带 S3 凭据，AK / SK 加密落库、脱敏展示；不同团队的对象存储相互独立。 |

### 权限与合规

| 维度 | 实现 |
|------|------|
| 四层权限 | 团队角色 RBAC、文档级 ACL（allow / deny）、文档密级与用户可见等级、连接器源端 ACL 继承，逐层收窄。 |
| 调用主体 | 区分自然人（subject）与应用 / Agent（actor），actor 由平台权威声明、调用方不可自报；应用侧 scopes 与用户权限取交集，空集直接拒绝。 |
| 拒绝优先 | ACL 采用 deny 优先、管理员豁免；权限过滤得到空集时用哨兵 `-1` 终止，避免退化成全库检索。 |
| 授权治理 | 授权变更、文档入库、额度扩容走审批流；权限可视化、定期复核，组织用户同步并支持离职回收。 |
| 缓存一致性 | 规则变更递增权限版本，使检索缓存失效；命中缓存后仍按当前权限重判引用。 |

### 安全与审计

| 维度 | 实现 |
|------|------|
| 凭据管理 | API Key 支持 scope、过期与撤销；平台签发 5 分钟短效 token；撤销 Key 同时切断推送与 token。密钥以 `ENC:v2` 信封加密存储，支持轮换。 |
| 注入防护 | 问答与咨询双通道护栏分开配置；问答护栏拦截注入、越狱、系统提示词探测与指令泄露，命中后拒绝回答并记录审计。 |
| 审计覆盖 | 操作审计覆盖读、拒绝与失败；Langfuse 记录链路，检索分析统计查询量、零结果率、耗时与召回来源。 |

### 质量与可靠性

| 维度 | 实现 |
|------|------|
| 质量门禁 | 评测数据集、召回指标与发布门禁；入库前有零向量告警、切块质量检查和扫描页 OCR 面积占比校验。 |
| 证据可核验 | 引用到 item / chunk / 页码 / 单元格，带诊断快照；证据支撑度与拒答在调用 LLM 之前执行；引用键只在本轮授权上下文中有效。 |
| 失败可控 | 多路召回单路失败只跳过该路并可降级；任务失败重试与死信队列；检索缓存默认关闭，跨权限边界的请求不缓存。 |
| 可运维 | 动态配置目录只登记真正热更新的项；任务队列看板、日志与链路追踪齐全；模型连接测试只探活 `/models`，兼容 base_url 配到 `/v1`。 |

## 能力对比

对比以各项目公开 README 为主，结合公开源码和文档核对（2026-12-20）。「内置」指明确提供；「部分」指可选、需外接或只覆盖一部分；「—」指公开资料未见等价能力。这里比较的是产品取向，不是评分。

### RAG 内核

| 能力 | 知源 | [WeKnora](https://github.com/Tencent/WeKnora) | [RAGFlow](https://github.com/infiniflow/ragflow) | [Dify](https://github.com/langgenius/dify) | [FastGPT](https://github.com/labring/FastGPT) | [AnythingLLM](https://github.com/Mintplex-Labs/anything-llm) | [Onyx](https://github.com/onyx-dot-app/onyx) |
|------|------|------|------|------|------|------|------|
| 产品定位 | 企业知识库与 RAG 平台 | 知识框架：RAG / Agent / Wiki | RAG 引擎 + Agent | Agent / Workflow 构建平台 | AI Agent 构建平台 | All-in-one AI 应用 | 团队上下文层，50+ 应用接入 |
| 文档解析格式覆盖 | 44 种，与 WeKnora 对齐；HTML/EPUB 保留结构 | 44 种 | 深度文档理解、OCR、表格 | 文件与网页导入 | 多格式 + URL / CSV | 多格式 + 引用 | 索引文档，格式未列 |
| 文档上传 / 解析模板 | —（语义自动切分，无上传模板） | 检索块编辑 | 内置，多模板可选 | 知识管线配置 | QA 拆分、chunk 编辑 | 文档管线 | — |
| 分块方式 | LLM 语义边界 + 降级 + 质量门禁 | 检索块编辑、diff、回滚、调试面板 | 模板化切片，可视化调整 | 知识管线配置切分与索引 | 手动输入、QA 拆分、chunk 编辑 | 文档管线 | — |
| 多路召回 + 重排 | 五路召回 + weighted / RRF | 混合检索、RRF | 多路召回 + 融合重排 | 知识管线检索 | 混合检索 + 重排 | 向量检索 | 混合索引（向量 + 关键词） |
| 查询分档路由 | 内置，L0–L3 + queryMode 覆盖 | — | — | — | — | — | — |
| Agentic 多跳检索 | 内置，规则拆分 + 有界轮次 + RRF，零额外 LLM | 多步 Agent | Agentic Retrieval | Workflow 编排 | Flow 编排 | — | Agentic RAG |
| 专家模式证据追链 | 内置，零 LLM、三重预算、fail-safe | 自动化 Agent | — | — | — | — | Deep Research 多步研究 |
| 知识新鲜度衰减 | 内置，五档预设 + 指数 / 高斯 / 线性 | — | — | — | — | — | — |
| 检索后校正 / 上下文扩展 | 内置，Corrective RAG + 父子块上下文 | 检索块调试 | — | — | — | — | — |
| 引用溯源 | item / chunk / 页码 / 单元格 + 诊断快照 | 引用到原文段落 | 引用快照 + 溯源 | 检索段落测试 | 对话引用可反馈、删改 | 源引用 | — |
| 拒答 / 证据支撑度 | 内置（默认关） | — | — | — | — | — | — |
| Prompt 注入护栏 | 问答 / 咨询双通道 | — | — | — | — | — | 企业版自定义代码拒绝敏感查询 |
| 缓存安全边界 | 权限版本失效 + 命中后重判 | — | — | — | — | — | — |
| 知识图谱 | 可选 Neo4j | Wiki graph / 知识图谱 | 知识编译生成 Graph | — | — | — | — |
| 知识编译 / Wiki | — | 内置 Wiki | Wiki / Graph / Tree 等 | — | — | — | — |
| Agent / 工作流 | 多步 Agent + 工具调用 | 多步 Agent、自动化、沙箱 | Agentic Retrieval | 可视化 Workflow + Agent + 沙箱 | Flow 编排 + 双向 MCP | No-code Agent + 技能 | Custom Agents + Deep Research + 沙箱 + Actions |
| MCP / HTTP API / Webhook | 内置 | MCP、API Key | API | API、MCP、沙箱 | 双向 MCP、OpenAPI | MCP、Developer API | MCP + Slack / Discord bot + Chrome 扩展 |
| 模型接入 | OpenAI 兼容注册，自带 Key | 31 家供应商 | 可配 LLM / Embedding / Reranker | 多模型供应商 | 模型调用 | 本地引擎 + 主流供应商 | 主流供应商 + 本地（Ollama / LiteLLM / vLLM） |
| 数据源连接器 | 飞书 / Confluence / Jira / URL / HTTP | 飞书 / Confluence / GitLab / Notion 等 | 网站 / Sitemap / BigQuery 等 | 文件 / 网页 | URL / CSV / API 知识库 | 文档上传 | 50+ 应用 |
| 评测 / 质量门禁 | 内置 | — | — | — | 应用评测 | — | — |
| 可观测 | Langfuse + 检索分析 | Langfuse | — | Opik / Langfuse / Phoenix | 全链路日志 | — | 企业版 Analytics + Query History |
| 部署 | Docker Compose / 源码 | Docker / K8s / 自建 | Docker / 源码 | Docker Compose | Docker / Sealos | Docker / 多平台模板 | Docker / K8s / Helm / Terraform，可气隙 |

### 平台治理与调用方

| 能力 | 知源 | [WeKnora](https://github.com/Tencent/WeKnora) | [RAGFlow](https://github.com/infiniflow/ragflow) | [Dify](https://github.com/langgenius/dify) | [FastGPT](https://github.com/labring/FastGPT) | [AnythingLLM](https://github.com/Mintplex-Labs/anything-llm) | [Onyx](https://github.com/onyx-dot-app/onyx) |
|------|------|------|------|------|------|------|------|
| 个人空间 + 团队库 + 平台管理 | 内置 | 多工作区 RBAC | — | 工作区；SSO / RBAC 在商业版 | — | 多用户、自定义角色（Docker） | 工作区；SSO / SCIM / RBAC 在企业版 |
| 文档级 ACL（allow / deny） | 内置（user / team 主体，deny 优先） | —（工作区 RBAC + 资源归属） | — | 商业版 RBAC | — | 自定义角色（Docker） | 细粒度权限随连接器同步 |
| 文档密级 + 用户可见等级 | 内置（默认关） | — | — | — | — | — | — |
| 连接器同步带权限 | 部分；飞书 / Confluence / Jira 源端 ACL 继承，身份映射 + fail-closed，覆盖 4 类外部源 | — | — | — | — | — | 内置；50+ 应用同步元数据与权限，检索按用户可见范围过滤 |
| 权限过滤失败策略 | 空集哨兵 `-1`，拒绝退化全库检索 | — | — | — | — | — | — |
| 人 / 应用 / Agent 双主体 | 内置；subject + actor，actor 由平台权威声明 | MCP principal；无 subject / actor 分离 | — | API / Web App；无双主体 | — | MCP 继承调用者权限 | MCP 继承调用者权限 |
| 应用侧 scopes 收窄 | 内置；用户权限 ∩ 应用范围，空集拒绝 | — | — | — | — | — | — |
| 短效 token / API Key 生命周期 | 内置；平台签发 5 分钟 token，撤销 Key 同时切断推送与 token | 租户 API Key | — | — | OpenAPI | Developer API | — |
| API Key 过期 / scope / 撤销 | 内置 | — | — | — | — | — | — |
| 授权变更审批 / 权限可视化 / 定期复核 | 内置 | — | — | — | — | — | — |
| 组织用户同步 / 离职回收 | 内置 | 租户成员 / 邀请 | — | 工作区 | — | — | SCIM 用户配置（企业版） |
| 审计覆盖读 / 拒绝 / 失败 | 内置 | 工作区审计 | — | 运行日志、Tracing | 运营日志、调用链 | — | Query History（企业版） |
| 团队配额 + 扩容申请 | 内置硬拦截 + 申请审批 | 工作区配额 | — | — | — | — | — |
| 团队自带 S3 凭据 | 内置，AK / SK 加密存储 | 工作区多存储实例 | MinIO 等 | — | — | — | — |
| 密钥信封加密 + 轮换 | 内置，`ENC:v2` | 凭据管理 | — | — | — | — | — |
| 动态配置目录 | 内置；只登记真正热更新的项 | 环境变量 | 配置 | 配置 | — | 配置 | 配置 |
| 模型连接测试 | 只探活 `/models`，兼容 `/v1` | 模型管理 | 模型配置 | 模型供应商 | 模型调用 | 本地引擎 / 供应商 | 模型供应商 |
| 入库质量护栏 | 零向量告警 + 切块质量门禁 + 扫描页面积占比 OCR | 分块调试面板、解析追踪 | 模板切片、深度文档理解 | 知识管线 | chunk 编辑、QA 拆分 | 文档管线 | — |
| 任务失败重试 / 死信队列 | 内置 | 任务队列 | 工作流 | 工作流日志 | 调用链日志 | 定时任务 | 后台 worker 同步 |

这两张表要说明的不是功能多少，而是三条取舍：

- 权限做到文档 ACL、文档密级、连接器源端 ACL 和调用主体四层，而不是停在工作区 RBAC。
- 调用方区分 subject 与 actor，让应用和 Agent 代用户调用时，权限、审计和 Key 生命周期都能收口。
- 内核把证据可核验与失败可控做进主链路：引用到单元格、拒答、注入护栏、缓存边界、降级和质量门禁。
- 检索做成可插拔的增强链路：查询分档、Agentic 多跳、专家模式证据追链、Graph RAG、新鲜度衰减和 Corrective RAG 都可单独开关，默认只走基线，增强失败回退到基线结果。

相对薄弱的两块也在表里如实标出：连接器同步带权限我们已做源端 ACL 继承，但外部源只覆盖飞书、Confluence、Jira，远少于 Onyx 的 50+ 应用；文档上传走语义自动切分，没有 RAGFlow 那种可选的解析模板库。可视化 Flow、知识编译和通用 Agent 执行面同样不在当前重心。这些是产品定位的差异，不是完成度排序。

## 检索与问答实现

### 召回与融合

生产检索同时调用五路召回，权重如下：

| 召回方式 | 权重 |
|----------|------|
| 向量语义 | 0.50 |
| BM25 关键词 | 0.35 |
| 标题 | 0.15 |
| 图谱实体锚定 | 0.10 |
| 标签 | 0.05 |

同一分块被多路命中时，每多命中一路加 0.05。

融合方式默认 `weighted`：各路分数经 max-norm 归一化后加权求和。可切换为 `RRF`（Reciprocal Rank Fusion，k=60），只看排名，不依赖分数尺度。

每路召回独立记录健康状态：连续失败 3 次标记 ERROR 并降级，成功一次重置。单路失败只跳过该路，其余结果照常融合。

Python 侧的 `multi_recall_worker` 用于评测和参数搜索，不承载前端生产流量。生产检索编排在 Java 的 `SearchDomainService`，两侧权重和融合口径保持一致。

### 查询分档与 Agentic 检索

查询先分档再检索，共四档：L0 单跳直接检索；L1 否定 / 排除类查询，扩大召回后按对比锚点和排除词抑制；L2 多跳查询，拆成 2–3 个子问题并行召回后做 RRF 融合；L3 专家模式证据追链。调用方可用 `queryMode=L0|L1|L2|EXPERT|AUTO` 显式覆盖，供 A/B 评测和问题定位。L3 只认显式 opt-in，不进入 AUTO 自动路由，默认关闭。

L2 多跳对显式并列问句做规则拆分，不调用 LLM，最多 3 轮（硬上限 5），连续 2 轮没有带来新 chunk 即停；任一轮失败保留已融合证据退出，不把增强变成查询故障。

L3 专家模式以基线或 L2 结果为证据池，按三个原子动作迭代找新证据。`follow_reference` 从命中片段抽取书名号、`[[wiki]]`、`sourceRef`、"见 X 文档"等引用线索，作为定向 query 再召回一轮；线索用 Pearce 风格规则抽取，只取真实出现的引用模式，不猜测。追链全程零 LLM 调用，受轮次（≤5）、单轮动作数、墙钟超时三重预算约束；每轮召回都经知识库权限过滤，按 itemId + chunkNo 去重，任一步异常保留当前证据返回。

### Graph RAG

知识图谱以 Neo4j 为可选后端（graph profile），在检索链路中有三处作用：实体锚定作为五路召回路之一（权重 0.10）；多跳问题从 query 提取实体名，取各知识库局部子图的关联分块，去重后并入候选作为额外证据，不覆盖原结果；Graph-to-Text 把局部子图序列化为自然语言，在启用图上下文时注入问答 prompt。

无实体或空图返回空串，图谱关闭时不请求 Python / Neo4j。子图补召回仅在无 filters / exclude / itemScope 且查询被判为多跳时触发。

### 知识新鲜度衰减

重排后按知识新鲜度对结果衰减并重排，五档预设：

| 预设 | 衰减模型 | 半衰期 | 最低新鲜度 |
|------|----------|--------|------------|
| REALTIME | 指数 | 7 天 | 0.5 |
| RECENT | 指数 | 90 天 | 0.3 |
| STANDARD（默认） | 指数 | 365 天 | 不过滤 |
| LONGTERM | 线性 | 730 天 | 不过滤 |
| PERMANENT | 不衰减 | — | 不过滤 |

指数衰减为 `freshness = initialConfidence × 0.5^(ageDays / halfLife)`，另支持高斯与线性模型。参数优先级为：文档 `ext_attrs` 显式参数 > 请求 `minFreshness` > 预设 > 全局默认。低于最低新鲜度的结果被过滤；衰减与过滤有单元测试覆盖。

### 检索后校正与上下文扩展

检索不足时按 Corrective RAG 简化版改写 query 重检一次；命中分块可按 `contextWindow` 扩展相邻上下文窗口。所有增强、重排、衰减、扩展完成后统一截断，保证返回条数不突破调用方设定的 topK。

### 文档切分

文档按段落判断语义边界：候选边界带前后各 2 段上下文，由 LLM 判断话题是否变化；置信度低于 0.5 的边界不采纳。

降级规则如下：

- 段落不足 3 段时跳过 LLM。
- 短于 50 字的段落先合并。
- 调用超时或异常时，整批按非边界处理。
- 置信度全部低于阈值时，按普通段落切分。

切分后执行质量检查：长度、空白比、句子完整性、孤立表格行、Jaccard 重复、代码质量、语义连贯性。只丢弃空内容和重复内容，其他问题记录警告。

### 引用与溯源

服务端在组装上下文时分配 `citationKey`，只有本次授权上下文中的键会被标记为有效。引用指向 item / chunk / 页码，表格可定位到单元格，例如 `系统清单!B3`。

每次问答记录 `groundingStatus`、引用覆盖率和证据内容指纹。诊断快照接口可对比同一问题在修改 Prompt 或检索参数前后的差异。

引用表示答案与检索证据建立了链接，不代表事实已经过语义验证。

### 可信度与拒答

答案生成侧输出 0–1 的证据支撑度分数：

- top-1 命中分：0.5
- top-N 平均分：0.3
- 证据条数充分度：0.2

命中数不足期望值时按比例扣分，避免单条高分但证据孤立导致分数虚高。

拒答在检索完成、调用 LLM 之前执行：top-1 分数低于阈值（默认 0.3）时直接返回拒答，不调用 LLM。证据支撑度和拒答默认关闭，异常按 fail-open 处理。FAQ 使用独立阈值，只检索不回答的请求不进入拒答流程。

### 注入防护

问答入口的注入护栏拦截四类内容：提示词注入、越狱、系统提示词探测、指令泄露。规则要求出现动作意图（忽略 / 输出 / 假装等），不按敏感词命中拦截。

该护栏与面向 AI 助手的咨询护栏分开配置。咨询护栏有 14 条规则，限制源码和凭据索取；知识库问答中的「密码策略」「API Key 怎么配置」属于合法查询，不使用该套规则。命中后拒绝回答，不进入检索和 LLM，并记录审计日志。问答护栏默认启用。

### 检索缓存

检索缓存默认关闭。以下请求不缓存：

- 带 `filters`、`exclude`、`sortBy` 的请求。
- 启用声明式关系扩展的请求，结果依赖图库实时状态。

缓存判定逻辑放在独立类中，便于单测。

### 查询改写

检索前执行规则化改写：简繁统一、中文数字归一化（「三」→「3」）、代词补全（「它是什么」→「它的具体信息」）、停用词移除。一期用规则，不调用 LLM。

## 可替换的后端

| 组件 | 选项 |
|------|------|
| LLM / Embedding / Reranker | OpenAI 兼容接口，自行注册模型连接并填 Key；个人空间与团队各自隔离 |
| 向量数据库 | Qdrant |
| 关键词检索 | OpenSearch / Elasticsearch |
| 知识图谱 | Neo4j（可选 profile） |
| 对象存储 | MinIO / RustFS / SeaweedFS；团队级自带 S3 凭据 |
| 文档来源 | 本地上传、飞书 / Confluence / Jira / URL 导入、HTTP API 推送 |
| 文档解析引擎 | 内置解析器；可按文件类型挂外部 HTTP 引擎（MinerU / WeKnora 兼容服务 / 自建深度解析），失败自动回退内置 |
| 联网搜索 | Bing / Google / DuckDuckGo / Tavily / 智谱 / SearXNG |
| 可观测 | Langfuse（可选 profile） |

## 架构

![知源 AI-RAG 系统架构](docs/images/architecture.svg)

前端是 Vue 3 控制台。Java 服务负责鉴权、知识库、检索编排、评测、审计和对外 API；Python 服务负责文档解析、分块、向量化和索引构建。两者通过内部 HTTP 通信，重任务走 MQ 异步回调。

| 目录 | 说明 |
|------|------|
| `ai-rag-service-java` | Java 服务，Spring Boot 4 / JDK 21，多模块 Maven（`common` / `dao` / `framework` / `service` / `web`） |
| `ai-rag-service-python` | Python 服务，FastAPI / Python 3.11+，文档解析与索引流水线 |
| `ai-rag-web` | Web 控制台，Vue 3 / Vite / Ant Design Vue |
| `docs` | 使用文档，从[这里](docs/README.md)开始 |
| `examples/extensions` | 扩展点样例（Java SPI / Python 解析器） |
| `deploy` | 部署辅助脚本 |

图谱、观测等组件按需启用，不需要时可关闭对应 profile。

## 客户端与集成

| 入口 | 用途 |
|------|------|
| [Web 控制台](http://localhost:8081) | 建库、导入、问答、团队管理、评测 |
| [HTTP API](docs/http-api.md) | 将检索和问答接入外部系统，按 API Key 限制能力与知识库范围 |
| [MCP Server](docs/mcp-api.md) | 通过 Streamable HTTP 将知识库发布给 Cursor、Claude 等 MCP 客户端 |
| [Webhook](docs/external-api.md) | 推送入库成功 / 失败、审批通过、任务死信等事件 |
| [数据源连接器](docs/prd-source-http.md) | 从飞书、Confluence、URL 或 HTTP 推送同步外部内容 |
| [联网搜索](docs/configuration.md) | Agent 在知识不足时联网检索，搜索 provider 可插拔 |

## 文档

使用文档在 [`docs/`](docs/README.md)，按场景查找：

| 场景 | 文档 |
|------|------|
| 接入 | [对外 API 总览](docs/external-api.md) · [HTTP API](docs/http-api.md) · [MCP API](docs/mcp-api.md) · [MCP 客户端接入](docs/mcp-client-guide.md) |
| 部署运维 | [配置指南](docs/configuration.md) · [对象存储替换](docs/object-storage.md) · [环境配置与运维](docs/deployment-and-operations.md) |
| 功能 | [FAQ](docs/faq-guide.md) · [结构化来源接入](docs/prd-source-http.md) · [评测指南](docs/evaluation-guide.md) |
| 二次开发 | [扩展体系](docs/extension-guide.md) |
| 接口细节 | [字段字典与错误码](docs/api-fields-and-errors.md) |

## 参与开发

欢迎 Issue 和 PR。动手前先读 [CONTRIBUTING.md](CONTRIBUTING.md)，里面有分支约定、代码规范、二开扩展阶梯和敏感信息要求。

流程：Fork → 建分支 → 提交 → 本地自检 → 开 PR。提交信息使用 Conventional Commits（`feat:` / `fix:` / `docs:` / `test:` / `refactor:`）。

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

改代码时同步更新对应文档；新增配置项需走配置准入，不保留裸 key。

</details>

## 许可

[Apache License 2.0](LICENSE) · [NOTICE](NOTICE) · [安全政策](SECURITY.md) · [变更日志](CHANGELOG.md)
