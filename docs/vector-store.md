# 向量库可替换设计（Qdrant / Milvus）

> 目标：向量库不绑定单一产品。默认 Qdrant，原生支持 Milvus 作为第二后端；一个开关切换，
> Java 检索侧与 Python 写入侧同时生效，应用代码不动。关键词检索（BM25/标题/标签）始终走
> OpenSearch，与向量库解耦——不需要为了 BM25 再接一套 OpenSearch，也不需要拿 ES 当向量库。

## 1. 为什么只做两家

- **Qdrant**：默认，轻量、开箱即用，核心链路默认依赖。
- **Milvus**：分布式向量库的事实选择之一，社区与生态广泛支持，是"需要换"时最常见的目标。
- **不做 pgvector**：除非本来就重度使用 PostgreSQL 的数据库能力，否则很少为向量功能单独选 PG。
- **不做 ES kNN**：BM25 已用 OpenSearch，再拿 ES 做向量等于接两套 ES，语义重复、收益低。

## 2. 两侧抽象

向量库同时被两个服务使用，必须两侧一致：

| 侧 | 改造前 | 改造后 |
|---|---|---|
| Java 检索 | `SearchDomainService` 注入唯一实现 `QdrantGateway` | `VectorStore` 端口已有；`QdrantGateway` / `MilvusGateway` 二选一，`@ConditionalOnProperty(name=rag.vector-store.type)` 控制 |
| Python 写入 | `ingest_dispatcher` / 各 worker 直接 `QdrantClient(...)` | 新增 `vector_store.VectorStore` 协议 + `create_vector_store(settings)` 工厂；`QdrantClient` 与 `MilvusClient` 均满足协议 |
| 配置 | 只有 `QDRANT_*` | 新增 `VECTOR_STORE_TYPE`（qdrant/milvus）+ `MILVUS_*`；两侧共用 |

`VectorStore` 协议覆盖写入/删除/版本切换/检索/实体向量等全部方法，`QdrantClient` 鸭子类型满足，
无需继承；新增后端只需实现同一协议，不改调用方。

## 3. 数据模型对齐

Milvus 用 REST API v2（无 SDK 依赖），字段布局对齐 Qdrant：

| 概念 | Qdrant | Milvus |
|---|---|---|
| 主键 | point id = uuid5(chunk_id) | `chunk_id` VarChar 主键 |
| 向量 | `vector` | `vector` FloatVector |
| payload | Qdrant payload | Milvus 动态字段 `$meta`（create 时 `enableDynamicField=true`） |
| 版本隔离 | `is_effective != 0` 排除 | 同名字段 + 布尔表达式 `is_effective != 0` |
| 版本切换 | alias 原子切换 | `set_effective_version` 就地改标记（见"已知限制"） |

## 4. 启动方式

```bash
# Qdrant（默认）
docker compose up -d

# Milvus（含 etcd + 内部 minio，profile 隔离）
VECTOR_STORE_TYPE=milvus docker compose --profile milvus up -d
```

切换前确认两侧一致：Python 的 `.env` 与 Java 的环境变量都设 `VECTOR_STORE_TYPE=milvus`。
两个后端的数据不互通，切换等于换一套向量数据，需重新入库（或各自保留数据、按需切换）。

## 5. 配置项

| 变量 | 默认 | 说明 |
|---|---|---|
| `VECTOR_STORE_TYPE` | `qdrant` | `qdrant` / `milvus` |
| `QDRANT_URL` / `QDRANT_API_KEY` | `http://127.0.0.1:6333` | Qdrant 连接 |
| `MILVUS_URL` / `MILVUS_API_KEY` | `http://127.0.0.1:19530` | Milvus REST 连接 |
| `MILVUS_COLLECTION` | `rag-chunk` | chunk 集合名 |
| `MILVUS_METRIC_TYPE` | `COSINE` | `COSINE` / `L2` / `IP` |

> 向量维度（2026-12-29 A 方案）：集合维度不在 `.env` 配置，由 Python 首次入库时按实际
> Embedding 向量长度创建/校验；模型管理页 `defaultDimension` 为唯一来源（Java / Python 均不再读取
> `QDRANT_VECTOR_SIZE` / `MILVUS_VECTOR_SIZE` / `rag.*.vector-size`）。

## 6. 已知限制

- **版本切换**：Milvus REST API v2 没有标准的"按 filter 更新标量字段"端点，`set_effective_version`
  的就地标记更新在不支持该端点的版本上会降级（记录日志、不阻断）。排期定时生效依赖版本切换，
  使用 Milvus 时建议先验证目标版本的 update 能力；Qdrant 路径不受影响。
- **实体向量**：GraphRAG 实体集合同样建在 Milvus，字段为 name/type/description/kb_id；
  检索语义与 Qdrant 一致。
