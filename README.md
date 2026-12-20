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
  <a href="#可替换的后端">后端</a> ·
  <a href="#架构">架构</a> ·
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
