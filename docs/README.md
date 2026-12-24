# AI-RAG 使用文档

面向平台使用者、接入方与运维工程师的文档。项目概览与快速启动见仓库根目录 [README.md](../README.md)。

## 按场景找文档

| 你想做什么 | 文档 |
|---|---|
| **通过页面使用系统**（建库、导文档、问答、审批、平台运营，不写代码） | [使用指南](guide/README.md) |
| **不通过 Web UI、纯 API 接入平台**（先看这个） | [对外 API 总览](external-api.md) |
| 部署、配置环境变量、改一个开关 | [配置分层与操作指南](configuration.md) |
| 接外部 S3 存储（MinIO / RustFS / SeaweedFS / AWS） | [对象存储替换](object-storage.md) |
| 环境准备、上线检查、故障排查、备份回滚 | [环境配置与运维手册](deployment-and-operations.md) |
| 用 HTTP 调用检索 / 问答 / 知识库管理 | [HTTP API 参考](http-api.md) |
| 用 Claude Desktop / Cursor / 自研 Agent 经 MCP 接入 | [MCP API 参考](mcp-api.md) · [MCP 客户端接入指南](mcp-client-guide.md) |
| 管理 FAQ 问答对 | [FAQ 使用指南](faq-guide.md) · [FAQ API](faq-api.md) |
| 把外部 PRD 数据同步进来 | [结构化 PRD 来源 HTTP 接入](prd-source-http.md) |
| 查接口字段含义、错误码 | [接口字段字典与错误码](api-fields-and-errors.md) |
| 想扩展平台（不直接改源码） | [二开扩展体系](extension-guide.md) |
| 跑检索/答案评测、配判官、看质量指标 | [RAG 评测指南](evaluation-guide.md) |

## 文档清单

- **guide/** — **页面使用指南（wiki 式多页）**：面向通过界面操作系统的用户，入口 [guide/README.md](guide/README.md)。按任务组织，含入门、工作区、知识库、配置与运营四个部分与权限速查 FAQ，页间可互跳。
- **external-api.md** — **对外 API 总览（接入方唯一入口）**：能力全景、三种鉴权方式、全量端点速查表、分册导航。不通过 Web UI 的调用方从这里开始。
- **configuration.md** — 配置分三层（`.env` 部署期 / DB 运行期 / 代码默认值），新增配置的准入三件套，用户操作示例。
- **object-storage.md** — `ObjectStorage` 抽象、S3 兼容后端切换、环境变量与 Docker override。
- **deployment-and-operations.md** — 环境层级、生产配置建议、部署前检查、上线流程、日常运维、故障排查、备份恢复。
- **http-api.md** — 对外 HTTP REST 接口：检索、问答、知识库/知识对象管理、FAQ、跨系统发布。
- **mcp-api.md** — 对外 MCP 协议工具清单与调用示例（Streamable HTTP）。
- **mcp-client-guide.md** — 各类 AI 客户端接入本平台的配置示例。
- **faq-guide.md** — FAQ 概念、创建与管理、与检索问答的关系。
- **faq-api.md** — FAQ 增删改查接口。
- **prd-source-http.md** — 外部系统通过受限 HTTP 发布结构化 PRD 数据的协议。
- **api-fields-and-errors.md** — 接口字段字典与错误码规范。
- **extension-guide.md** — 四级扩展阶梯（配置 → 扩展点 → 侧载 → 改源码），MCP Client 与 Webhook 等侧载能力。
- **evaluation-guide.md** — 三种评测模式（id/anchor/answer）、answer 模式判官配置与忠实度/幻觉率/相关度、门禁只上报不阻断的定位。

> 设计决策、方案评审与内部开发文档不随开源仓库发布；如需了解实现细节，以源码为准。
