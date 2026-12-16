# Python 服务基础模板

基于公司 CI/CD 规范的 Python FastAPI 项目模板。使用此模板可快速创建符合发布规范的 Python 服务。

## 快速开始

```bash
# 1. 克隆模板，修改为自己的项目名
git clone <本仓库地址> my-service
cd my-service

# 2. 安装依赖
uv sync

# 3. 启动服务（默认 dev 环境）
ENV=dev ./start.sh

# 4. 验证健康检查
curl http://localhost/health
# 返回: OK
```

## 项目结构

```
├── app/
│   ├── main.py              # 入口：加载配置、创建 FastAPI app、uvicorn 启动
│   ├── api/
│   │   ├── health.py        # GET /health 健康检查（无认证）
│   │   └── __init__.py
│   └── core/
│       ├── logging.py       # JSON 日志配置（仅 stdout）
│       └── __init__.py
├── docs/
│   └── conventions.md       # 完整规范文档
├── .github/
│   └── copilot-instructions.md  # IDE Copilot 自动加载的规范约束
├── .env                     # 公共配置（所有环境共享的默认值）
├── .env.dev                 # dev 环境专属配置
├── .env.test                # test 环境专属配置
├── .env.uat                 # uat 环境专属配置
├── .env.pro                 # pro 环境专属配置
├── pyproject.toml           # 项目元数据 + 依赖声明（uv 管理）
├── uv.lock                  # 精确锁文件（需提交到 git）
├── start.sh                 # 服务启动脚本
└── README.md
```

## 环境配置

配置采用分层加载，优先级从低到高：

```
.env（公共默认值）→ .env.<ENV>（环境专属覆盖）→ 真实环境变量（K8s/CI 注入，最高）
```

**`.env`（公共，所有环境共享）**
```dotenv
SERVICE_CODE=ai-rag-service-python   # 替换为实际服务编码
LOG_LEVEL=INFO
```

**`.env.<ENV>`（各环境只写与公共不同的值）**
```dotenv
ENV=dev
LOG_LEVEL=DEBUG               # dev 环境覆盖为 DEBUG
BASE_API=http://127.0.0.1:8080/api
MYSQL_ENABLED=true
REDIS_ENABLED=true
OBJECT_STORAGE_ENABLED=true
QDRANT_ENABLED=true
SEARCH_ENABLED=true
```

启动时通过 `ENV` 环境变量指定环境，支持 `dev` / `test` / `uat` / `pro`，默认 `dev`：

```bash
ENV=test ./start.sh
```

## 依赖管理

项目使用 [uv](https://docs.astral.sh/uv/) 管理依赖：

```bash
# 安装所有依赖（含开发依赖）
uv sync

# 仅安装生产依赖（CI/镜像构建）
uv sync --no-dev

# 添加新依赖
uv add httpx

# 添加开发依赖
uv add --dev pytest-cov

# 升级依赖
uv lock --upgrade
```

> `uv.lock` 锁定所有传递依赖的精确版本，**必须提交到 git**，确保各环境构建完全一致。

兼容说明：

- `pyproject.toml` + `uv.lock` 是本项目依赖的唯一权威来源。
- `requirements.txt` 仅用于需要 `pip install -r requirements.txt` 的兼容场景，不作为日常开发的主入口。

## 规范速查

| 规范项 | 值 |
|---|---|
| 监听端口 | `80`（硬编码，不可修改） |
| 日志输出 | stdout，JSON 格式，级别由 `LOG_LEVEL` 控制 |
| 健康检查 | `GET /health` → HTTP 200 + `OK`，不可加认证 |
| root_path | `/<SERVICE_CODE>`，由环境变量 `SERVICE_CODE` 配置 |
| Dockerfile | 随仓库提供（根目录 `Dockerfile`） |
| .gitlab-ci.yml | 随仓库提供，可按需调整 |

## 新增业务 API

在 `app/api/` 下新建模块，在 `main.py` 中注册路由：

```python
# app/api/user.py
from fastapi import APIRouter
router = APIRouter(prefix="/users", tags=["users"])

@router.get("/")
async def list_users():
	...
```

```python
# app/main.py — create_app() 中添加
from app.api import user
app.include_router(user.router)
```

## AI RAG 骨架增量

当前目录已按一期 Python Worker 边界追加了第一版骨架：

- app/api/internal: Java 调用的同步增强接口
- app/worker/consumer: 任务消费入口
- app/worker/ingest: 解析与分片链路占位
- app/worker/search_enhance: rerank 与 rewrite 占位
- app/infra: Java 回调、模型、存储客户端占位
- tests: 最小测试基线

当前已完成的最小闭环：

1. `POST /internal/search/rewrite`
2. `POST /internal/search/rerank`
3. `TaskStateMachine`：`pending -> processing -> success/failed/canceled`
4. `TaskConsumer`：按任务类型路由到 ingest 链路
5. ingest 最小闭环：parse -> chunk -> vector upsert -> search index
6. Python 最小测试基线已通过

后续实现应优先继续补齐：

1. 文档解析器族与按文件类型路由
2. 清洗阶段与结构化标准化阶段
3. 重试补偿、心跳续租、超时回收
4. Java 任务回调协议与真实任务源对接
5. 模型调用适配层与 embedding/rerank 接入

当前运行约定：

- 单元测试默认使用内存任务队列与内存锁，避免被本地残留中间件状态污染。
- 需要联调本地 MySQL / Redis / MinIO / Qdrant / OpenSearch 时，在 `.env.<ENV>` 或真实环境变量里显式开启对应的 `*_ENABLED=true` 开关。
