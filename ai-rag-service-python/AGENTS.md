# ai-rag-service-python 开发备忘

## 启动命令

```powershell
# Windows（带热重载）
python -m uvicorn app.main:app --host 0.0.0.0 --port 8000 --log-level info --reload

# Linux / macOS
./start.sh
```

## .env 配置

从 `.env.example` 复制一份 `.env`，填入数据库/Redis/对象存储等基础设施连接信息。

**模型配置不写 `.env`**：Embedding / Rerank / LLM 的模型端点与密钥统一由 Java Web
「系统设置 → 模型管理」维护在 `kb_model` 表；Java 在运行时把配置随任务 payload
或 `model_params` 下发给 Python（ocr/rerank/ask/route/hyde/multihop 均已下发，其中 route/hyde/multihop 经 Java `LlmModelConfigResolver` 解析）。
Python 启动不再读取或探活模型端点。

`.env` 中仅保留模型**运行参数**（如 `EMBEDDING_TIMEOUT_MS` /
`RERANK_TOP_N` / `RERANK_TIMEOUT_MS`）与超时/开关类配置；Embedding 批大小改由页面参数中心动态配置 `embedding.batch-size`（默认 16，1~256），不再读取 `EMBEDDING_BATCH_SIZE`；评测判官不再读取 `EVAL_JUDGE_*`，仅由 Java 下发 `judge_model_params`。未配置模型时相关能力明确报错或保守降级。

## 功能总览

### 一、Internal API（Java 调用）

> 完整路由清单以 `app/api/internal/routes.py` 与 `ai-rag-doc/RAG内部接口协议（Java↔Python）.md` 为准；所有 Java → Python 接口前缀均为 `/internal`（Python → Java 回调才是 `/internal/rag/`）。

| 接口 | 功能 |
|------|------|
| `POST /internal/search/rewrite` | Query 改写（规则引擎） |
| `POST /internal/search/rerank` | Rerank 精排（模型 + 降级兜底） |
| `POST /internal/tasks/trigger` | 任务手动触发 |
| `POST /internal/tasks/recover` | 超时任务恢复 |

### 二、任务消费

| 文件 | 功能 |
|------|------|
| `task_models.py` | 12 种任务类型枚举 |
| `task_state_machine.py` | Pending → Processing → Success/Failed/Canceled |
| `task_consumer.py` | 轮询 → 抢占 → 路由 → 回调 Java |
| `retry_policy.py` | 指数退避，最多 3 次 |

### 三、文档处理流水线（入库 Worker）

| 步骤 | 文件 | 能力 |
|------|------|------|
| 解析 | `parser_registry.py` + `parser_service.py` | PDF/docx/xlsx/HTML/Markdown/TXT 解析 |
| 清洗 | `cleaner_service.py` | 9 步清洗：断行修复、页眉页脚、全半角统一、段落去重等 |
| 分片 | `chunk_service.py` | 6 种策略：固定大小/标题层级/段落/FAQ/表格/混合 |
| 向量化 | `model_clients.py` | httpx 异步调 Embedding API，失败零向量降级 |
| 入库 | `ingest_dispatcher.py` | 串联全流程 + 双写保护 + 重复文件去重 + 版本化写入 |

### 四、双写一致性

按设计文档"先建后删"原则：

```
写入阶段: Qdrant → OpenSearch（任一路失败回滚另一路 + 写补偿记录）
删除阶段: DELETE_INDEX 独立路由 → 按 item_id 清理旧版本索引
版本切换: 写临时索引 {collection}-{version} → Java 原子切换 → Python 清理旧索引
```

### 五、数据同步

| 文件 | 能力 |
|------|------|
| `sync_orchestrator.py` | `run_sync()` 同步数据源 / `run_reindex()` 索引重建 |

### 六、在线检索增强

| 文件 | 能力 |
|------|------|
| `rewrite_worker.py` | Query 改写：去代词补全、合并问句 |
| `rerank_worker.py` | Rerank 精排 |
| `multi_recall_worker.py` | 向量 + BM25 + 标题 三路召回融合 |

### 七、基础设施

| 文件 | 能力 |
|------|------|
| `storage.py` | Qdrant + OpenSearch 读写删（含内存降级） |
| `mysql_client.py` | 任务/补偿记录/重复检测 |
| `redis_client.py` | 分布式锁/心跳 |
| `java_gateway.py` | 任务完成回调 Java |
| `model_clients.py` | Embedding/Rerank/LLM 三模型客户端 |
| `config.py` | 所有配置集中管理，读环境变量 |

### 八、不在 Python 端（Java 负责）

- 权限与审计
- 知识库 CRUD / 成员管理
- 检索主链路编排（Java 直查 ES/Qdrant）
- MCP 接口
- 查询日志
- 版本切换路由
