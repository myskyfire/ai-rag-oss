# AI-RAG · 企业级知识库平台

> 面向企业的检索增强生成（RAG）知识库平台：文档接入 → 智能分块 → 混合检索 → 知识问答 → 质量评测，全链路开源、可私有化部署。

[![License](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-21-orange.svg)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-brightgreen.svg)](https://spring.io/projects/spring-boot)
[![Python](https://img.shields.io/badge/Python-3.11%2B-blue.svg)](https://www.python.org/)
[![Vue](https://img.shields.io/badge/Vue-3-42b883.svg)](https://vuejs.org/)

---

## 1. 这是什么

AI-RAG 是一套可直接私有化部署的企业知识库系统。它不是 Demo，而是在真实业务中演进过的工程化平台，包含：

- **文档接入**：PDF / Word / Excel / PPT / Markdown / HTML / 图片，支持多模态与 OCR
- **智能分块**：语义分块 + Parent-Chunk 上下文扩展 + 切片质量检查
- **混合检索**：向量召回 + BM25 关键词召回 + 标题召回 + GraphRAG 实体锚定，RRF / 加权融合可选
- **知识问答**：ReAct Agent + 工具调用 + 流式输出 + 会话历史 + 联网搜索
- **质量评测**：数据集、评测任务、指标对比、门禁判定（CI 可调用）
- **企业能力**：多租户、RBAC 四档角色 + 审批流、知识库成员权限、配额治理、审计留痕、PII 扫描、死信队列与指数退避
- **文档治理**：文档级密级 / 自定义元数据 / 标签闭环、知识库可见等级、生命周期审批
- **开放集成**：MCP Server（被调）+ MCP Client（挂外部工具）、出站 Webhook、API Key 最小权限、跨系统 Bearer Token
- **可观测**：Langfuse 链路埋点、检索质量指标落库、任务看板
- **二开友好**：L1 配置 → L2 扩展点 → L3 侧载 → L4 源码 四级扩展体系

## 2. 架构总览

```
┌──────────────────────────────────────────────────────────────┐
│                     ai-rag-web (Vue 3)                       │
│        知识库管理 / 文档检索 / 智能问答 / 评测 / 运维          │
└───────────────────────────┬──────────────────────────────────┘
                            │ HTTP / SSE
┌───────────────────────────▼──────────────────────────────────┐
│          ai-rag-service-java (Spring Boot 4.2 / JDK 21)      │
│  控制平面：鉴权·知识库·分块管理·检索编排·评测门禁·审计·        │
│            MCP Server + MCP Client + 出站 Webhook             │
└──────┬──────────────────────────────────┬────────────────────┘
       │ 内部 HTTP                         │ 直连
┌──────▼──────────────────────┐   ┌────────▼──────────────────────┐
│ ai-rag-service-python       │   │ MySQL · Redis                 │
│ Data Plane：解析·分块·       │   │ S3 兼容对象存储                │
│  向量化·索引·图谱构建        │   │ (MinIO / RustFS / SeaweedFS)   │
└─────────────────────────────┘   │ Qdrant · OpenSearch · Neo4j    │
                                  │ Langfuse · SearXNG             │
                                  └───────────────────────────────┘
```

**职责边界**：Java 是控制平面（业务逻辑、权限、事务、对外 API），Python 是数据平面（重 IO 的文档处理与索引构建）。

## 3. 仓库结构

| 目录 | 技术栈 | 说明 |
|------|--------|------|
| `ai-rag-service-java` | Spring Boot 4.2 · JDK 21 · MyBatis-Plus · Spring AI 2.1 | 控制平面，多模块 Maven |
| `ai-rag-service-python` | FastAPI · Python 3.11+ · 多格式解析 | 数据平面，文档解析与索引（纯逻辑单测已接入 CI，无需中间件） |
| `ai-rag-web` | Vue 3 · Vite · Ant Design Vue | Web 控制台 |
| `docs` | Markdown | **使用文档**：部署、配置、API/MCP 接入、运维、二开（[索引](docs/README.md)） |
| `examples/extensions` | Java / Python | L2 扩展点实现样例（SPI / 解析器） |
| `deploy` | Shell / YAML | 部署辅助脚本（SeaweedFS / SearXNG 等） |

## 4. 快速开始

### 4.1 前置依赖

| 组件 | 版本 | 必需 | 用途 |
|------|------|------|------|
| Docker + Compose | 24+ / v2 | ✅ | 一键启动全部中间件与应用（最简路径） |
| JDK | 21+ | ⬜ | 本地开发 Java（构建用） |
| Maven | 3.9+ | ⬜ | 本地构建 Java |
| Node.js | 20+ | ⬜ | 本地构建前端 |
| Python | 3.11+ | ⬜ | 本地运行 Python 服务 |

> 若只做本地开发、不用 Compose，还需自行准备 MySQL 8 / Redis / S3 兼容存储 / Qdrant，OpenSearch 与 Neo4j 可选。

### 4.2 一键启动（Docker Compose）

```bash
cp .env.example .env
# 编辑 .env：至少设置 MYSQL_PASSWORD、S3_SECRET_KEY
docker compose up -d
# 启动后进入 Web「系统设置 → 模型管理」，启用并配置至少 1 个 Embedding 和 1 个 LLM 模型（含 API Key）
```

启动后访问：

- Web 控制台：`http://localhost:8081`（`WEB_PORT`），Java API：`http://localhost:8080`（`JAVA_SERVICE_PORT`），Python 服务：8000（`PYTHON_SERVICE_PORT`）
- 对外 HTTP API / MCP Server：见 [HTTP API 参考](docs/http-api.md)、[MCP API 参考](docs/mcp-api.md)

**可选组件按需开启**（不启则不拉起对应容器）：

```bash
docker compose --profile graph up -d         # Neo4j 图谱
docker compose --profile observability up -d # Langfuse 可观测
docker compose --profile websearch up -d    # SearXNG 联网搜索
docker compose --profile full up -d         # 全部
```

**S3 存储可替换**：默认 MinIO；改 `.env` 的 `S3_PROVIDER=rustfs` 或 `seaweedfs`，并叠加对应 override 文件即可切换：

```bash
# RustFS
docker compose -f docker-compose.yml -f docker-compose.s3-rustfs.yml up -d
# SeaweedFS
docker compose -f docker-compose.yml -f docker-compose.s3-seaweedfs.yml up -d
```

详见 [对象存储替换](docs/object-storage.md)。

### 4.3 本地开发构建

```bash
# Java
cd ai-rag-service-java && mvn -DskipTests install

# Python（测试无需外部中间件，conftest 已隔离）
cd ai-rag-service-python && python -m pytest tests -q

# 前端
cd ai-rag-web && npm ci && npm run build
```

## 5. 配置

**部署期配置单一入口是根目录 `.env`**（已提交 `.env.example` 作为模板，`.env` 本身被 `.gitignore` 忽略）。15 个分组覆盖端口、数据库、S3、向量库、模型、安全、功能开关、联网搜索、可观测、跨系统准入，以及 L3 侧载的 MCP Client / Webhook。运行期的开关与阈值（模型、团队配置、标签、审批等）仍走 Web 界面 / DB。

新增任何配置必须满足"准入三件套"，见 `CONTRIBUTING.md`；分层原则与操作示例见 [配置分层与操作指南](docs/configuration.md)。

## 6. 企业级能力

| 能力 | 说明 |
|------|------|
| 权限与审批 | 四档角色（OWNER/ADMIN/MEMBER/VIEWER）、上传审批默认开启、管理员豁免留痕、平台超管独立审计链 |
| 文档级元数据 | 可见等级、标签、`ext_attrs` 自定义属性；标签从创建→检索→MCP 全链路闭环 |
| 失败处理 | 指数退避、可重试/永久失败分类、死信表 + 前端下钻 UI |
| 检索质量 | 向量 + BM25 + 标题/标签多路召回，RRF / 加权可切换；命中率/MRR/NDCG 落库 |
| 评测门禁 | 数据集、评测任务、指标对比、CI 可调用的门禁判定 |
| 可观测 | Langfuse 链路埋点、检索缓存命中率、任务看板阶段维度 |
| 集成开放 | MCP Server（对外工具）、MCP Client（挂载外部工具）、出站 Webhook、API Key 最小权限、跨系统 Token |
| 二开友好 | 四级扩展阶梯；Java SPI + Python 解析器目录发现，均不改主线 |

## 7. 文档

面向使用者的文档在 [`docs/`](docs/README.md)，按场景索引：

- **部署与配置**：[配置分层与操作](docs/configuration.md) · [对象存储替换](docs/object-storage.md) · [环境配置与运维](docs/deployment-and-operations.md)
- **接口接入**：[HTTP API](docs/http-api.md) · [MCP API](docs/mcp-api.md) · [MCP 客户端接入指南](docs/mcp-client-guide.md) · [字段字典与错误码](docs/api-fields-and-errors.md)
- **功能使用**：[FAQ 指南](docs/faq-guide.md) · [FAQ API](docs/faq-api.md) · [结构化 PRD 来源接入](docs/prd-source-http.md)
- **扩展开发**：[二开扩展体系](docs/extension-guide.md) —— 配置 → 扩展点 → 侧载 → 改源码的四级阶梯

设计决策与内部评审文档不在开源仓库内；实现细节以源码为准。

## 8. 贡献

欢迎 Issue 与 PR。先读 [CONTRIBUTING.md](CONTRIBUTING.md)（设计先行、改代码必改状态清单、配置准入三件套）。各子仓库规范见 `ai-rag-service-java/AGENTS.md`、`ai-rag-service-python/AGENTS.md`。二次开发请按 [二开扩展体系](docs/extension-guide.md) 的四级阶梯从轻到重选择，并在 PR 说明停在哪一级。

## 9. 许可证

[Apache License 2.0](LICENSE) · [NOTICE](NOTICE) · [安全政策](SECURITY.md) · [变更日志](CHANGELOG.md)
