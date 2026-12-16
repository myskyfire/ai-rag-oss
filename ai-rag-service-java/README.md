# AI RAG 知识库平台

企业内部 RAG（检索增强生成）知识库平台，支持文档上传、解析、向量化入库、多路召回检索，以及基于 kb_member 的成员权限管理。

---

## 🏗 架构总览

![架构图](./docs/rag-architecture.excalidraw)

> 打开方式：拖入 [excalidraw.com](https://excalidraw.com) 或 VS Code 装 Excalidraw 插件

```
┌────────────────────────────────────────────────────┐
│                    前端 (Vue)                       │
│                 ai-rag-web                         │
├────────────────────────────────────────────────────┤
│              Java 服务层                            │
│        ai-rag-service-java                         │
│  Controllers → UseCases → Domain → Repository      │
│  + Auth/ACL + MCP + Gateway                       │
├────────────────────────────────────────────────────┤
│            Python Worker 层                         │
│       ai-rag-service-python                        │
│  入库: 解析→清洗→分片→Embedding                     │
│  检索: 多路召回→Rerank→Query改写                    │
│  OCR: PaddleOCR + 多模态LLM描述                     │
├────────────────────────────────────────────────────┤
│              存储 & 基础设施                         │
│  MySQL · Qdrant · ES · MinIO · Redis · 外部LLM      │
└────────────────────────────────────────────────────┘
```

---

## 📦 仓库结构

| 仓库 | 用途 | 技术栈 |
|------|------|--------|
| [ai-rag-service-java](.) | 后端 API、业务逻辑、权限 | Java 21 / Spring Boot / MyBatis-Plus |
| [ai-rag-service-python](../ai-rag-service-python) | 文档处理、向量化、OCR、检索增强 | Python 3.11 / FastAPI / PaddleOCR |
| [ai-rag-web](../ai-rag-web) | 前端管理界面 | Vue 3 / Ant Design Vue |
| [ai-rag-doc](../ai-rag-doc) | 设计文档 | Markdown |

---

## 🚀 快速开始

### 前置依赖

- JDK 21+
- Python 3.11+
- MySQL 8.0+
- Qdrant
- Elasticsearch / OpenSearch
- MinIO
- Redis

### 启动 Java 服务

```bash
cd ai-rag-service-java
mvn spring-boot:run -pl ai-rag-web -Dspring-boot.run.profiles=dev
```

### 启动 Python Worker

```bash
cd ai-rag-service-python
pip install -r requirements.txt
python app/main.py
```

### 启动前端

```bash
cd ai-rag-web
npm install
npm run dev
```

---

## 📂 Java 模块说明

```
ai-rag-service-java/
├── ai-rag-common/      # 公共：响应体、异常、枚举、TraceId
├── ai-rag-framework/   # 框架：认证(Sa-Token)、SSO、跨系统身份
├── ai-rag-dao/         # 数据层：Entity、Mapper、Repository
├── ai-rag-service/     # 业务层：UseCase、Domain Service、Gateway
└── ai-rag-web/         # Web 层：Controller、拦截器、全局异常
```

### 核心功能

| 模块 | 入口 | 说明 |
|------|------|------|
| 知识库管理 | `KnowledgeBaseController` | CRUD + 配置 + 成员管理 |
| 知识对象 | `KnowledgeItemController` | 文件上传、文本录入、版本回滚 |
| 检索 | `SearchController` | 语义检索 + 多路召回 |
| 问答 | `AskController` | RAG 问答 |
| FAQ | `FaqController` | 结构化 FAQ 管理 |
| MCP | `RagMcpToolService` | 6 个 MCP 工具（外部 AI Agent 调用） |
| 权限 | `PermissionCheckService` | kb_member + ACL 双层权限 |
| 任务 | `TaskController` | 异步任务追踪、重试、取消 |
| 聊天 | `ChatbotController` | Chatbot 智能体 + QA 流水线 |

### 数据库表

| 表 | 用途 |
|------|------|
| `kb_knowledge_base` | 知识库 |
| `kb_knowledge_base_member` | 知识库成员（权限核心） |
| `kb_item` | 知识对象（文档/文件夹） |
| `kb_item_chunk` | 分片 |
| `kb_faq` | FAQ |
| `kb_acl_rule` | ACL 细粒度规则 |
| `kb_task` | 异步任务 |
| `kb_query_log` | 查询日志 |
| `kb_feedback_log` | 用户反馈 |

---

## 🔐 权限模型 (V1.2)

**成员制，不用 team_id：**

- `public` 知识库全员可检索
- `private` 知识库仅 `kb_member` 表内成员可访问
- 角色：owner → admin → member → readonly
- 创建者自动成为 owner，可管理成员
- 检索时基于 `kb_member` 表过滤，不依赖 HR 组织结构

> 详见 [权限模型设计文档](../ai-rag-doc/RAG权限模型详细设计文档.md)

---

## 🔗 相关链接

- [设计文档](../ai-rag-doc/README.md)
- [项目主页](https://github.com/airag/ai-rag)
