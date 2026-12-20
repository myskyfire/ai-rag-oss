# 知源（AI-RAG）

一套可以私有化部署的企业知识库。把文档放进来，然后像和人对话一样问它问题——答案会带上引用来源。

[![License: Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
[![Java 21 / Spring Boot](https://img.shields.io/badge/Java%2021%20·%20Spring%20Boot%204-orange.svg)](ai-rag-service-java/pom.xml)
[![Vue 3 / Python 3.11](https://img.shields.io/badge/Vue%203%20·%20Python%203.11-42b883.svg)](ai-rag-web)

---

## 它能做什么

- **把各种文档变成可检索的知识**：PDF、Word、Excel、PPT、Markdown、HTML、图片都能导入，扫描件走 OCR，长文档做语义分块并保留上下文。
- **问问题，拿到有出处的答案**：向量检索 + 关键词检索 + 知识图谱多路召回，答案逐句标注来自哪份文档的哪一段。
- **支持多轮对话和工具调用**：Agent 会拆解问题、查知识库、必要时联网搜索；流式输出，能记住上下文。
- **多人协作、权限分明**：个人空间私有，团队协作库按角色（拥有者/管理员/成员/只读）授权，文档可设密级和审批；支持多团队、多租户隔离。
- **运营和评测闭环**：FAQ 管理、检索质量分析、评测数据集与门禁、失败重试与死信队列、操作审计。
- **方便接进现有系统**：对外提供 HTTP API 和 MCP 协议，可以让 Cursor、Claude Desktop 或自研 Agent 直接查询；出站 Webhook 和 API Key 做集成与最小权限控制。
- **好二次开发**：配置、扩展点、侧载、改源码四级方式，越往后才越动主线代码。

## 快速开始

最简单的方式是 Docker Compose，一个命令起全部依赖（MySQL、Redis、对象存储、向量库、两个服务、前端）。

```bash
cp .env.example .env
# 编辑 .env，至少设置 MYSQL_PASSWORD 和 S3_SECRET_KEY
docker compose up -d
```

启动后打开 `http://localhost:8081`，进「系统设置 → 模型管理」配好至少一个 Embedding 模型和一个 LLM 模型（含 API Key），就可以建库传文档了。

- Web 控制台：`http://localhost:8081`
- Java API：`http://localhost:8080`
- Python 服务：`http://localhost:8000`

可选组件按需开启，不开就不拉容器：

```bash
docker compose --profile graph up -d           # Neo4j 知识图谱
docker compose --profile observability up -d   # Langfuse 链路追踪
docker compose --profile websearch up -d       # SearXNG 联网搜索
docker compose --profile full up -d            # 全部
```

对象存储默认 MinIO，也能换成 RustFS 或 SeaweedFS，改 `.env` 的 `S3_PROVIDER` 并叠加对应 compose 文件即可，见[对象存储替换](docs/object-storage.md)。

本地开发构建：

```bash
cd ai-rag-service-java && mvn -DskipTests install
cd ai-rag-service-python && python -m pytest tests -q
cd ai-rag-web && npm ci && npm run build
```

## 架构

前端是 Vue 3 控制台；后端拆成两部分：Java 负责控制平面（鉴权、知识库、检索编排、评测、审计、对外 API），Python 负责数据平面（文档解析、分块、向量化、索引构建这类重 IO 的活）。两者通过内部 HTTP 通信。

存储依赖 MySQL、Redis、S3 兼容对象存储（MinIO / RustFS / SeaweedFS）、Qdrant（向量）、OpenSearch（关键词），图谱和观测用 Neo4j、Langfuse，都是可选的。

| 目录 | 说明 |
|------|------|
| `ai-rag-service-java` | 控制平面，Spring Boot 4.2 / JDK 21，多模块 Maven |
| `ai-rag-service-python` | 数据平面，FastAPI / Python 3.11+，文档解析与索引 |
| `ai-rag-web` | Web 控制台，Vue 3 / Vite / Ant Design Vue |
| `docs` | 使用文档，从[这里](docs/README.md)开始 |
| `examples/extensions` | 扩展点样例（Java SPI / Python 解析器） |
| `deploy` | 部署辅助脚本 |

## 配置

部署期的配置集中在根目录 `.env`，模板是 [.env.example](.env.example)，覆盖端口、数据库、对象存储、向量库、模型、安全开关等。运行期的开关和阈值（模型、团队配置、标签、审批等）在 Web 界面里改。配置分层的细节见[配置指南](docs/configuration.md)。

## 文档

面向使用者的文档都在 [`docs/`](docs/README.md)，按场景找：

- **接入**：[对外 API 总览](docs/external-api.md) · [HTTP API](docs/http-api.md) · [MCP API](docs/mcp-api.md) · [MCP 客户端接入](docs/mcp-client-guide.md)
- **部署运维**：[配置指南](docs/configuration.md) · [对象存储替换](docs/object-storage.md) · [环境配置与运维](docs/deployment-and-operations.md)
- **功能**：[FAQ](docs/faq-guide.md) · [结构化来源接入](docs/prd-source-http.md) · [评测指南](docs/evaluation-guide.md)
- **二次开发**：[扩展体系](docs/extension-guide.md)
- **接口细节**：[字段字典与错误码](docs/api-fields-and-errors.md)

设计决策与内部评审文档不随开源仓库发布，实现细节以源码为准。

## 参与开发

欢迎 Issue 和 PR。动手前先读 [CONTRIBUTING.md](CONTRIBUTING.md)，里面有设计先行、改代码同步改文档状态清单、配置准入这些约定。各服务还有各自的规范（`ai-rag-service-java/AGENTS.md`、`ai-rag-service-python/AGENTS.md`）。二次开发请从最轻的方式开始，在 PR 里说明你停在哪一级。

## 许可

[Apache License 2.0](LICENSE) · [NOTICE](NOTICE) · [安全政策](SECURITY.md) · [变更日志](CHANGELOG.md)
