# 配置分层设计：.env 作为唯一部署入口

> 目标：Docker 一键部署后，用户只改项目根目录的 `.env` 一个文件，不必进入任何容器、
> 不必逐个应用改配置文件。同时明确「哪些配置不属于 .env」，避免把运行期动态配置
> 错误地塞进静态文件，造成与 Web 界面冲突、改了不生效等问题。
>
> 结论基于源码实证，非想当然。验证记录见本文 §6。

---

## 1. 为什么要分层

配置分散是 Docker 化之后最容易被忽视的问题：代码里有配置、properties 里有配置、
Python 有 config.py、compose 里又传一遍环境变量、`.env` 里还有一份。如果不加治理，
用户会遇到两个极端：

- **改了不生效**：用户在 `.env` 里写了一个变量，但 compose 用「逐项白名单」传环境变量，
  没显式列出的变量根本进不了容器 —— 改了等于没改。
- **改错地方**：把知识库级开关、模型密钥、权限配置写进 `.env`，但这些配置实际存数据库、
  由 Web 界面管理 —— 改 `.env` 不但不生效，还会误以为系统坏了。

解法是把配置按**生命周期**分成三层，各归其位：

| 层 | 名字 | 存放位置 | 谁改 | 生效方式 |
|---|---|---|---|---|
| 第 1 层 | 部署期静态配置 | 根目录 `.env` | 部署者 | 改完 `docker compose up -d` 重建容器 |
| 第 2 层 | 运行期动态配置 | 数据库 + Web 界面 | 管理员/用户 | 界面保存即生效，无需重启 |
| 第 3 层 | 代码内默认值 | `application*.properties` / `config.py` | 开发者 | 只在 1、2 层都没设置时兜底 |

---

## 2. 第 1 层：进 .env 的部署期静态配置

判定标准：**跟部署环境绑定、一旦部署很少变动、且需要按环境区分**的配置。

- **宿主机端口映射**：`WEB_PORT` / `JAVA_SERVICE_PORT` / `MYSQL_PORT` 等
- **中间件连接与凭据**：MySQL / Redis / Qdrant / OpenSearch / S3 / Neo4j 的密码、bucket、密钥
- **安全与账号**：管理员初始密码、API Key 加密密钥、跨系统准入密钥
- **全局功能开关**：审批流开关、密级过滤、问答护栏、缓存、熔断、重试参数等 `RAG_*`

### 2.1 统一入口的实现机制

`docker-compose.yml` 给 java-service / python-service 都加了：

```yaml
env_file:
  - path: .env
    required: false
environment:
  # 只有「容器内固定值」才在这里显式声明
  MYSQL_HOST: mysql
  S3_ENDPOINT: ${S3_ENDPOINT_INTERNAL:-http://minio:9000}
  ...
```

效果（源码实测，见 §6）：

1. `.env` 里**所有**变量自动进入两个应用容器。用户新增任何变量（哪怕是自定义的
   `CUSTOM_BRAND_NAME`）都不用改 compose —— 彻底解决「改了不生效」。
2. `environment` 段显式声明的值**优先级高于** `env_file`，所以容器内网地址
   （`mysql` / `redis` / `qdrant` / `opensearch` / `minio`）可以稳定覆盖 `.env` 里
   面向宿主机的 `127.0.0.1`，两者互不干扰。
3. `required: false` 保证用户就算没 `cp .env.example .env` 也能启动（用代码默认值），
   不会因缺文件直接报错。

### 2.2 一个必须区分的细节：宿主机地址 vs 容器内地址

`.env` 里同一个中间件可能有两个地址：

- `S3_ENDPOINT=http://127.0.0.1:9000` —— 宿主机上的工具（mc / 浏览器）访问用
- `S3_ENDPOINT_INTERNAL=http://minio:9000` —— 容器内 Java/Python/Langfuse 访问用

**为什么必须拆开**：此前 compose 用 `${S3_ENDPOINT:-http://minio:9000}` 做容器内地址，
而 `.env` 里 `S3_ENDPOINT=127.0.0.1:9000` 会把默认值顶掉，导致容器内 Java 去连
`127.0.0.1:9000`（容器自己），对象存储全面连不上。这是一个真实的部署故障，本次一并修复，
新增 `S3_ENDPOINT_INTERNAL` 专供容器内使用。

其他中间件（MySQL/Redis/Qdrant/OpenSearch/Neo4j）没有对外暴露 `*_INTERNAL` 变量，
是因为它们的容器内地址在 compose 里**固定写死**为服务名，不读 `.env`，不存在这个坑。
S3 之所以特殊，是因为要支持替换为外部 MinIO/RustFS/SeaweedFS/AWS S3，需要保留可配置性。

---

## 3. 第 2 层：不进 .env 的运行期动态配置

判定标准：**由用户/管理员在运行时改变、或按知识库/团队/用户维度隔离**的配置。
这类配置放 `.env` 有三个坏处：改了要重启容器（无法热更新）、无法按租户隔离、
与 Web 界面显示的值不一致造成困惑。

明确不进 `.env` 的清单（源码中这些配置的存储位置）：

| 配置 | 实际存放 | 管理入口 |
|---|---|---|
| 知识库级开关（think 模式、GraphRAG、fusionStrategy、metadataSchema、chunk 问题生成） | `kb_knowledge_base.ext_attrs`（JSON；无独立 `kb_config` 表，2026-12-29 校准） | 知识库设置页 |
| LLM / Embedding / Rerank 模型注册表与每个模型的 Key | `kb_model` | 系统管理→模型管理 |
| 联网搜索引擎实例（SearXNG / Tavily / Bing 等）及密钥 | 数据库 | 系统管理→联网搜索 |
| 用户、团队、角色、成员审批策略 | `sys_user` / `sys_team` 等 | 系统管理→用户/团队 |
| 文档密级、用户可见等级（clearanceLevel） | `kb_item.ext_attrs` / `sys_user.ext_attrs` | 文档属性 / 用户管理 |
| FAQ 审批词表、标签字典 | 数据库 | FAQ / 标签管理页 |
| Prompt 版本 | 数据库 | 提示词管理 |

> 模型配置没有「`.env` 默认端点」这一层：Embedding / Rerank / LLM 的注册表、模型名、
> API URL 与密钥只存 `kb_model`，由 Web「系统设置 → 模型管理」维护。Java 运行时解析后
> 随任务 `payload.embeddingConfig` 或接口 `model_params` 下发给 Python
> （ocr/rerank/ask/route/hyde/multihop 均已下发）；Python 启动不读取、也不探活模型端点。上传文档前，
> 前端会校验是否已启用并配置至少 1 个 Embedding 和 1 个 LLM。

---

## 4. 第 3 层：代码内默认值

`application.properties` / `application-dev.properties` / `application-pro.properties` /
Python `config.py` 里的默认值保持不动，作用是：

- 用户没配 `.env` 时，系统仍能开箱启动（用安全默认值）；
- 作为「这个配置支持什么、默认值是什么」的权威文档。

本轮唯一改动是把 3 个此前硬编码的开关改为可被环境变量覆盖的形式（语义不变、默认值不变）：

```properties
rag.answer.citations-enabled=${RAG_ANSWER_CITATIONS_ENABLED:false}
rag.search.cache.enabled=${RAG_SEARCH_CACHE_ENABLED:false}
rag.search.routing.enabled=${RAG_SEARCH_ROUTING_ENABLED:true}
```

其余绝大多数开关本来已经是 `${VAR:default}` 形式，无需改。这样 `.env.example` 里列出的
`RAG_*` 变量与代码里的属性名一一对应，源码可见、不依赖 Spring 隐含的 relaxed binding。

---

## 5. 用户操作指南

### 5.1 首次部署

```bash
cp .env.example .env
# 编辑 .env：至少改密码类（MYSQL_PASSWORD / RAG_ADMIN_PASSWORD / RAG_SECRETS_ENCRYPTION_KEY）
docker compose up -d
# 启动后进 Web「系统设置 → 模型管理」，启用并配置至少 1 个 Embedding 和 1 个 LLM（含 API Key）
```

### 5.2 想改一个全局开关

在 `.env` 里改对应 `RAG_*` 值，然后：

```bash
docker compose up -d --force-recreate java-service python-service
```

### 5.3 想改知识库级/用户级配置

登录 Web 界面操作，**不要改 .env**。

### 5.4 接外部 S3（AWS 等）

```bash
# .env
S3_ENDPOINT_INTERNAL=https://your-bucket.s3.amazonaws.com
S3_FORCE_PATH_STYLE=false
S3_ACCESS_KEY=...
S3_SECRET_KEY=...
```

无需改应用代码；`object_key` 在数据库中不变（仍是逻辑路径）。

---

## 6. 验证记录（源码与运行时实证）

| 验证项 | 方法 | 结果 |
|---|---|---|
| env_file 全量注入 | `docker compose config` 渲染 java/python 容器环境 | `.env` 变量全部出现 |
| environment 覆盖 env_file | 用临时 compose 实测同名变量优先级 | `environment` 值胜出 |
| 新增变量无需改 compose | 在 `.env` 追加 `CUSTOM_BRAND_NAME` / `RAG_SEARCH_CACHE_ENABLED` 后渲染 | 两容器均自动透传 |
| 内网地址不被污染 | 渲染 java 容器 | `MYSQL_HOST=mysql`、`S3_ENDPOINT=http://minio:9000`（非 127.0.0.1）|
| Python 变量名映射 | 渲染 python 容器 | `MYSQL_DB` / `MYSQL_USER` / `REDIS_URL` 均按 `.env` 正确生成 |
| S3 endpoint 跟随 internal | 渲染 langfuse-web | `LANGFUSE_S3_EVENT_UPLOAD_ENDPOINT=http://minio:9000` |
| 全组合语法 | default / full / graph / observability / websearch / rustfs / seaweedfs / rustfs+full | 全部 `config --quiet` 通过 |

> 说明：本轮未实际执行 `docker compose up -d` 拉取镜像（避免长时间下载），
> 以上为配置渲染层验证。首次部署建议先 `docker compose config` 目视确认。

---

## 7. 边界与已知事项

- **数据卷不通用**：S3 三后端（MinIO/RustFS/SeaweedFS）磁盘格式不同，切换时不要复用
  `minio-data` 旧卷，需通过 `mc mirror` / `rclone` 做 S3 到 S3 迁移。
- **向量维度（A 方案，2026-12-29 已落地）**：维度唯一来源为模型管理页 `kb_model.defaultDimension`（1~8192 必填）；知识库切换/保存 Embedding 模型时自动同步维度并提示 reindex，连通性测试校验实际维度并告警。Java 不再按 `rag.qdrant.vector-size` / `rag.milvus.vector-size` 预建集合，Python 不再读取 `QDRANT_VECTOR_SIZE` / `MILVUS_VECTOR_SIZE`，集合由 Python 首次入库按实际向量长度创建/校验。
- **动态配置**：运行期并发/批大小改为页面可改（Redis hash `rag:dynamic-config`）：`task.max-concurrent`（默认 2，1~16）、`task.light-max-concurrent`（默认 0=总并发一半，0~16）、`embedding.batch-size`（默认 16，1~256）、`search.recall.max-pool-size`（默认 32，1~128），以及模型限流与多模态开关项；不再通过 `.env` 调整 `EMBEDDING_BATCH_SIZE`。
- **源端 ACL 周期全量重拉（连接器）**：不支持事件级反向探测，采用周期全量重拉。`rag.datasource.acl-refresh.enabled`（默认 `true`，环境变量 `RAG_DATASOURCE_ACL_REFRESH_ENABLED`）、`interval-ms`（默认 `300000`，`RAG_DATASOURCE_ACL_REFRESH_INTERVAL_MS`）、`initial-delay-ms`（默认 `30000`，`RAG_DATASOURCE_ACL_REFRESH_INITIAL_DELAY_MS`）、`batch-size`（默认 `50`，`RAG_DATASOURCE_ACL_REFRESH_BATCH_SIZE`）。执行面只回灌 `kb_item.acl_json`，失败保留旧快照 fail-closed，最迟一个周期生效；重拉计数 `refreshedCount/unchangedCount/failedCount` 会映射写入 `SourceSyncRun` 既有进度字段（`updatedCount=refreshedCount`、`syncedCount=refreshedCount+unchangedCount`），前端同步历史以「ACL 刷新」标记展示（见 `docs/connector-abstraction-design.md`）。
- **`.env` 不要提交**：项目 `.gitignore` 已忽略 `.env`，只提交 `.env.example`。
