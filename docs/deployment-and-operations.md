# RAG 环境配置与运维手册

## 1. 文档信息

| 项目 | 内容 |
|---|---|
| 文档名称 | RAG 环境配置与运维手册 |
| 适用范围 | 私有化部署的环境准备、上线检查、日常运维、故障排查与回滚 |
| 配套 | 部署步骤见根目录 [README.md](../README.md)；配置项分层见 [configuration.md](configuration.md) |

---

## 2. 这份文档覆盖什么

面向自建/运维 RAG 平台的工程师，覆盖从环境准备到上线后的完整运维生命周期：

1. 启动环境准备（基础设施、数据存储、外部服务）
2. 上线前检查清单
3. 生产环境关键配置项建议
4. 常见故障排查路径
5. 运维交接、灰度发布与回滚、备份恢复

---

## 3. 环境层级建议

建议至少区分以下环境：

1. `dev`
2. `test`
3. `staging`
4. `prod`

其中：
- `dev`：研发自测
- `test`：联调与测试
- `staging`：预发布 / 灰度前验证
- `prod`：正式生产

---

## 4. 环境配置清单总览

## 4.1 基础服务

- Java 控制平面
- Python Worker / 内部算法服务
- 前端静态站点
- 网关 / Nginx

## 4.2 数据与存储

- MySQL
- Redis
- Qdrant
- OpenSearch / Elasticsearch
- 对象存储

## 4.3 外部服务

- Embedding 服务
- Reranker 服务
- LLM 服务（一期预留）
- 飞书接口
- Confluence 接口

---

## 5. 生产环境关键配置项建议

## 5.1 Java 控制平面

1. 服务端口
2. 数据库连接
3. Redis 连接
4. Qdrant 地址
5. OpenSearch 地址
6. 对象存储地址
7. MCP 鉴权配置
8. 任务调度配置
9. 限流与熔断配置
10. 参数中心缓存刷新策略

## 5.2 Python Worker

1. Worker 并发数
2. 任务类型白名单
3. 解析超时
4. embedding 批大小
5. 模型地址与 token
6. 内存限制
7. CPU 限制

## 5.3 前端

1. `BASE_API`
2. `BASE_URL`
3. 登录地址
4. 检索开关
5. 问答开关
6. 同步开关
7. 任务中心开关

## 5.4 安全边界与线上部署注意事项

> 这一节是**上线前必须逐条确认的安全边界**，不是功能说明。应用层对部分内部端点**不做签名校验**，其安全完全依赖网络层隔离；docker-compose 默认端口绑定会把内部端点暴露到公网。上线前请按本节逐项核对。

### 5.4.1 `/internal/**` 的安全边界完全在网关 / 网络层（最重要）

- **应用层对 `/internal/**` 免登且不做签名校验**：`WebMvcConfig` 的入站拦截器只注册了 TraceId / CrossSystemAuth / AuditTrail，均不覆盖 `/internal/**`；`SaTokenConfig` 的登录拦截只针对 `/rag/**`；`CrossSystemAuthInterceptor` 也只挂 `/rag/**` + `/mcp/**`。因此 `/internal/**` 的请求会**直接进入 Controller**，不经过任何入站鉴权拦截器。
- **现状清单（共 7 个端点，全部免签）**：
  | 端点 | 用途 |
  |---|---|
  | `POST /internal/rag/tasks/callback` | Python Worker 任务回调 |
  | `POST /internal/rag/tasks/stages` | Python Worker 阶段时间线上报 |
  | `POST /internal/rag/eval/callback` | Python Worker 评测回调 |
  | `POST /internal/rag/tuning/callback` | Python Worker 调优回调 |
  | `POST /internal/rag/datasources/{sourceId}/inventory-preview` | 数据源清点预览 |
  | `POST /internal/rag/org-users/sync` | 组织用户同步 |
  | `POST /internal/rag/users/{userId}/offboard` | 离职处理 |
- **应用层只做业务幂等，不做身份校验**：`kb_callback_inbox` 的 `claim(caller, callbackId, type, subject, payload)` 只能防重放（同一 `callbackId` 不同内容返回 409），**不能防伪造**。任何人只要能直连到该端口，就能以合法载荷调用这些端点。
- **必须做的网络层隔离（任选其一，缺一不可）**：
  1. `docker-compose.yml` 中 Java 服务端口默认是 `${JAVA_SERVICE_PORT:-8080}:8080`，会监听 `0.0.0.0`。**线上必须改为仅绑定回环**（如 `127.0.0.1:8080:8080`）或只绑定内网网卡，**不得直接暴露公网**；
  2. 前置反向代理 / 网关只放行 `/rag/**`、`/mcp/**`、`/health/**`，**显式屏蔽 `/internal/**`**（以及非预期的上下文路径）；`/internal/**` 只允许内网服务网段 / 受控 `service-gw` 访问；
  3. 若已有 `service-gw`，由网关按 `sysid` + `sign-server-auth` 完成对 Python Worker 的服务身份校验，网关层拒绝不通过请求——**这个校验在网关做，Java 应用层不做**。
- **不要指望应用层再兜底**：此前存在的 `InternalCallbackAuthInterceptor`（v2 HMAC + Redis nonce）**从未被注册进拦截器链**，已删除；删除后如需真正的应用层验签，需要重新设计并在 Java/Python 两侧同时改（Python 侧 `app/infra/java_gateway.py` 当前只发 v1 三段 MD5，且不带 `x-callback-id`）。

### 5.4.2 `/rag/**` 与 `/mcp/**` 的鉴权通道（应用层强制）

- `/rag/**`（除 `/rag/auth/**`、`/rag/api-push/**`、`/health/**`）：Sa-Token 会话强制 `checkLogin`，未登录返回 401；
- `/rag/api-push/**`：独立 `X-API-Key`（`api:push`）鉴权，不走用户会话，控制器自行校验；
- `/mcp/**`：跨系统 Bearer Token / API Key，**fail-closed**——无身份或令牌解析失败直接 401（`rag.cross-system.mcp-auth-required` 默认 `true`，灰度回退才显式设 `false`，不符合安全基线）；
- `GatewayAuthFilter`（`@Order(HIGHEST_PRECEDENCE)`）只识别 `web-sign-server-auth` 头并打诊断日志、设置 `CROSS_SYSTEM_AUTH` 属性，**不阻断请求**，不能把它当成鉴权屏障；
- Service Token 换取端点 `POST /rag/auth/service-token/exchange` **默认关闭**。对外开放前须显式开启（`RAG_SERVICE_TOKEN_EXCHANGE_ENABLED=true`），并配置强随机 `RAG_CROSS_JWT_SECRET` 与准入系统白名单（`systems[n]`）。

### 5.4.3 出站签名头与入站鉴权不要混淆

- `sysid`、`sign-server-auth`（v1 三段 `sysId|timestamp|MD5(sysId+timestamp+secret)`）是 **Java → Python 出站调用**、以及 Python → Java 经网关时携带的服务间签名头，由 `rag.auth.cross-system.sys-id` / `rag.auth.cross-system.access-key-secret` 配置；
- Java 应用层**不对入站请求**的 `sign-server-auth` 做二次验签，校验发生在网关层；
- 这两个配置项**不能删**（`HutoolPythonHttpInvoker` 等出站调用使用），生产务必通过环境变量注入，切勿写进配置文件。

### 5.4.4 上线前安全自检清单

- [ ] Java 服务端口未绑定 `0.0.0.0` 暴露公网（或已由反代屏蔽 `/internal/**`）
- [ ] 反代 / 网关只放行 `/rag/**`、`/mcp/**`、`/health/**`，`/internal/**` 仅内网可达
- [ ] `/mcp/**` 的 `RAG_MCP_AUTH_REQUIRED` 保持 `true`
- [ ] Service Token 换取端点按需开启，且 `RAG_CROSS_JWT_SECRET` 已配为强随机值
- [ ] `RAG_CROSS_SYS_ID` / `RAG_CROSS_ACCESS_KEY_SECRET` 通过环境变量注入，非硬编码
- [ ] 默认管理员密码已通过 `RAG_ADMIN_USERNAME` / `RAG_ADMIN_PASSWORD` 覆盖

---

## 6. 部署前检查清单

### 6.1 基础设施

- [ ] MySQL 可访问
- [ ] Redis 可访问
- [ ] Qdrant 可访问
- [ ] OpenSearch 可访问
- [ ] 对象存储可访问

### 6.2 应用服务

- [ ] Java 服务可启动
- [ ] Python Worker 可启动
- [ ] 前端可访问
- [ ] 网关配置正确

### 6.3 外部服务

- [ ] Embedding 服务可访问
- [ ] Reranker 服务可访问
- [ ] 飞书接口可访问
- [ ] Confluence 接口可访问

---

## 7. 上线流程建议

1. 执行数据库变更
2. 初始化必要种子数据
3. 初始化 Qdrant collection
4. 初始化 OpenSearch 索引
5. 发布 Java 控制平面
6. 发布 Python Worker
7. 发布前端
8. 验证健康检查接口
9. 灰度开放用户范围

---

## 8. 运维日常检查项

建议运维每日关注：

1. 服务可用性
2. 任务积压数量
3. 检索成功率
4. 接口平均耗时
5. 外部模型失败率
6. Qdrant / OpenSearch 状态
7. 磁盘与对象存储容量
8. MySQL 慢查询

---

## 9. 常见故障排查路径

## 9.1 上传成功但检索不到

优先检查：

1. `kb_item` 状态
2. `kb_item_chunk` 是否生成
3. `vector_status` 是否成功
4. `index_status` 是否成功
5. Qdrant / OpenSearch 中是否存在对应记录

## 9.2 同步任务失败

优先检查：

1. 数据源配置是否有效
2. 外部接口是否超时
3. `source_ref` 是否异常
4. 失败任务错误码

## 9.3 查询变慢

优先检查：

1. Qdrant 响应时间
2. OpenSearch 响应时间
3. rerank 耗时
4. 是否某次参数调优导致 topK/topN 过大

---

## 10. 回滚策略建议

## 10.1 应用回滚

1. 回滚前端静态资源
2. 回滚 Java 服务版本
3. 回滚 Python Worker 版本

## 10.2 参数回滚

1. 回滚参数版本
2. 关闭高风险实验参数
3. 关闭问答或 rerank 开关（必要时）

## 10.3 索引回滚

1. 回退到上一索引版本
2. 重新构建当前有问题的数据副本

---

## 11. 备份与恢复建议

## 11.1 MySQL

- 定期备份
- 关键表支持恢复演练

## 11.2 对象存储

- 原文件与中间产物定期备份

## 11.3 检索副本

- Qdrant / OpenSearch 不作为唯一事实源
- 必须保证可从 MySQL + 对象存储重建

---

## 12. 运维交接建议

上线前建议至少交付以下材料：

1. 环境配置清单
2. 部署拓扑说明
3. 启停流程
4. 健康检查方式
5. 常见故障排查手册
6. 回滚预案
7. 联系人清单

---

## 13. 结论

本手册汇总了从环境准备、部署前检查、上线流程到日常运维、故障排查与备份恢复的完整清单，可作为私有化部署的运维基线。部署步骤以仓库根目录 `README.md` 的「快速开始」为准；配置项以 `.env.example` 与 [配置分层说明](configuration.md) 为准。

