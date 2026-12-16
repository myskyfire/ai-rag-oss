# 开发平台Python项目模板

> 改模板已经集成 CI/CD 配置，新项目可以直接基于该模板开发自己的业务逻辑。

---

## 1. 技术栈

| 项目       | 选型                 |
|----------|--------------------|
| Web 框架   | FastAPI            |
| ASGI 服务器 | uvicorn            |
| 配置管理     | pydantic-settings  |
| 日志格式化    | python-json-logger |

## 2. 项目结构

```
project-root/
├── app/
│   ├── __init__.py
│   ├── main.py              # 入口文件
│   ├── api/
│   │   ├── __init__.py      # 业务路由注册
│   │   └── health.py        # 健康检查端点
│   └── core/
│       ├── __init__.py
│       ├── config.py         # 配置管理（环境变量）
│       └── logging.py        # 日志配置
├── requirements.txt
├── .gitignore
└── README.md
```

## 7. 技术栈




## 1. 监听端口

| 项目 | 值 |
|------|-----|
| 端口 | `80` |
| 绑定地址 | `0.0.0.0` |

- 服务 **必须** 监听 `0.0.0.0:80`。
- 不允许通过命令行参数或配置文件修改端口，端口号硬编码为 `80`。

## 2. 日志

| 项目 | 值 |
|------|-----|
| 输出目标 | 标准输出（stdout） |
| 格式 | JSON |
| 库 | `python-json-logger` |

- 日志 **必须** 输出到标准输出（stdout），**禁止** 写入文件（不允许使用 `FileHandler`、`RotatingFileHandler` 等）。
- 推荐使用 JSON 格式化，便于 Kubernetes 集群的日志采集系统（ELK / Loki）解析。
- 日志级别通过环境变量 `LOG_LEVEL` 控制，默认 `INFO`。

## 3. 健康检查

| 项目 | 值 |
|------|-----|
| 端点 | `GET /health` |
| HTTP 状态码 | `200` |
| 响应体 | `OK`（纯文本） |
| 认证 | **无**（必须跳过所有认证中间件） |

- 健康检查端点 **不能** 被任何认证、鉴权中间件拦截。
- 如果项目添加了全局认证中间件，**必须** 将 `/health` 加入白名单。
- Kubernetes 的 `livenessProbe` 和 `readinessProbe` 均指向此端点。

## 4. root_path（服务编码）

| 项目 | 值 |
|------|-----|
| 配置方式 | 环境变量 `SERVICE_CODE` |
| 默认值 | `{{SERVICE_CODE}}`（占位符） |
| 作用 | 作为 FastAPI 的 `root_path`，用于反向代理路径前缀 |

- 公司网关按 `root_path` 路由到对应服务，格式为 `/<service-code>`。
- FastAPI 实例化时通过 `root_path` 参数配置。
- 开发者创建新项目时，**必须** 将 `{{SERVICE_CODE}}` 替换为实际的服务编码。

## 5. CI/CD

| 项目 | 值 |
|------|-----|
| CI | GitLab CI（`.gitlab-ci.yml` 随仓库提供） |
| 部署目标 | Kubernetes 集群 |
| Dockerfile | 随仓库提供 |

- 仓库已包含 `.gitlab-ci.yml` 与 `Dockerfile`，可直接使用或按需调整。
- 项目需要提供 `requirements.txt` 供构建流程使用。
