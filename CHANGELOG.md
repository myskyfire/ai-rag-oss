# 变更日志

本项目的所有重要变更都会记录在此文件。

格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，
版本号遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

## [Unreleased]

### 新增

- **开源文档体系 `docs/`**：此前用户向文档混在 `ai-rag-doc/`（设计/评审文档，开源时不发布）里，README 有 7 处指向它，开源后会变死链。新建 `docs/` 分流 11 份用户向文档（HTTP/MCP API、MCP 客户端接入、FAQ、结构化 PRD 接入、字段字典/错误码、配置分层、对象存储、运维手册、二开体系）+ `docs/README.md` 场景索引；搬运时修正文档间交叉引用、去掉指向未发布设计文档的链接与起草口吻；README 7 处引用全部改指 `docs/`。校验：README 33 链接零断链、`docs/` 内部链接零断链。
- **Docker 构建上下文安全（`.dockerignore`）**：三个 `COPY . .` 服务此前无 `.dockerignore`，本机 `.env`（含真实 `MYSQL_PASSWORD`）、`.venv`、`node_modules`、`target/`、日志等会被打进构建上下文/镜像层。为三个构建上下文各补一份 `.dockerignore`： Python 排除 `.env*` + `.venv` + tests（且规避 `load_dotenv(".env", override=True)` 用镜像内配置覆盖运行期注入的问题），Java 排除 `.env*` + `**/target/` + 日志，Web 排除 `node_modules` + `html-*` 调试产物 + `.env.pro/.env.test`（**保留 `.env.development`**，为 `getEnv.js` 构建期硬依赖）。Docker 实测三组：必需文件全保留、敏感/大文件全排除。
- **版本号统一为 `0.1.0` 起步**：三端应用版本声明此前不一致（Java `1.0.0` / Python `0.1.0` / Web `1.0.0`），现统一为 `0.1.0` 作为开源首版号；同步 MCP Server 声明版本、MCP Client 标识版本与 CHANGELOG 首版条目。注意 SQL 迁移号（`V1.0.0__init` 等）为独立的脚本序列，不随应用版本调整。
- **L3 侧载能力（V1.15，2026-12-16）**：补齐二开四级体系的 L3 层，外部能力可双向"接进来 / 推出去"。
  - **MCP Client**：本项目作为 MCP client 经 Streamable HTTP 挂载外部 MCP server 工具，聚合进 Chatbot Agent。DB 动态配置（`external_mcp_server`，V1.59.0 迁移）+ `/rag/mcp-client` 管理端 CRUD/重连/列工具；复用 Spring AI 2.1 已有依赖，零新增 Maven 依赖；lambda 延迟连接不拖慢启动；单 server 失败降级、配置版本变化自动重连。默认关（`RAG_MCP_CLIENT_ENABLED=false`），3 单测。
  - **出站 Webhook / 事件订阅**：4 类事件白名单（`item.ingested`/`item.failed`/`review.approved`/`task.dead_letter`），接入入库回调、生命周期审批、死信调度三个真实业务节点；发布门面旁路降级（`rag.webhook.enabled` 默认关）；HMAC-SHA256 签名 + 指数退避 + 投递死信表（`V1.60.0` 迁移）；管理端订阅 CRUD + 按需测试投递（按订阅 id 精确投递，不广播）+ 死信查询。12 单测，修复重试次数上限未钳制缺陷（统一 `[1,10]`）。
  - **开源就绪度**：README 全面重写（版本/架构/15 组 `.env` 配置/多 profile/S3 切换/二开阶梯/文档索引）；CONTRIBUTING 与 SECURITY 同步；新增 issue/PR 模板与 dependabot；CI 接入 73 例 Python 纯逻辑单测（此前仅语法检查），补 `pytest-asyncio` 配置消除告警。设计见 `ai-rag-doc/二开扩展体系设计.md`，提交 `73b40f8` / `695265f`。
- **阶段 2 第一批：表格一等公民（合并单元格语义保留）**：新增 `excel_table.py`，Excel 解析从「逐行扁平拼 ` | `」升级为「合并单元格值填充到成员格 + 每行渲染『表头=值』自描述记录 + `tables` 结构化字段（含 `_row` 行号，为单元格级 citation 预留落点）」；探测表头行并保留列位置，避免数据列错位。补 5 条深度表格用例（京米系统交接清单 V3，23 个合并单元格 / 14 列，真实入库 item `2132664642982514691`）作门禁——旧 3 条 table 用例已满分无法当门禁。真实检索命中 5/5 全 top1（Hit/R/MRR/nDCG=1.000）；三档离线消融：旧扁平 0/5 → 仅表头前缀 2/5 → 表头+合并填充 5/5（表头贡献 +2、合并填充 +3），证明收益来自解析语义增强。顺带修正 eval-kit 内核 nDCG@k 在同 anchor 被多 hit 命中时会 >1 的缺陷。Python 398 测试通过，原 124 条评测无回归。**未做**：单元格三层信息/公式/行类型标注/复杂度路由/单元格级 citation 端到端（当前仍 chunk 级 `[S#]`）/多层列头向上拼接，明确留待后续。详见 `ai-rag-doc/eval-assets/eval-kit/阶段2表格深度评测报告.md`

- **系统无关评测套件 eval-kit**：把检索评测拆成「可移植 gold + 纯指标内核 + 每系统适配器」三层，同一份 124 条评测集可同时驱动 ai-rag 与 WeKnora。旧 gold 的 `(itemId, chunkNo)` 物理坐标改为**语义锚点**（`sha1(doc_key+section+fingerprint)`，fingerprint 为正文规范化片段），匹配与 chunkNo / itemId / 切分边界无关——换向量库、换切分策略、换 rerank 都不影响真值。`eval_core.py` 纯函数无 HTTP/系统依赖；`adapter_airag.py`、`adapter_weknora.py` 各自封装私有坐标与接口字段。回放验证：同刻重跑 Hit@10=0.952、MRR=0.850、negation 禁命中率 0.200 逐条全一致，Recall@10 的 2 条差异是修正旧版跨文档 seq 去重缺陷。详见 `ai-rag-doc/eval-assets/eval-kit/README.md`

- **阶段 1：查询分档路由 + 零成本增强**：新增无 LLM 依赖的 QueryRouter（L0 单跳 / L1 排干扰 / L2 agentic 多跳），请求可用 `queryMode` 显式覆盖做 A/B；L2 规则拆子问题 + RRF 融合 + 有界轮次与无新证据早停，L1 扩大召回一档后剔除排除短语与无对比锚点候选；新增 Level 0 元数据前缀 `contextLabel` 并在 ASK prompt 中使用；响应与 trace 回传档位/判据，档位进入缓存键；阶段 0 同集 A/B：Hit@10 0.944→0.960、R@10 0.872→0.899，multihop R@10 0.633→0.744，negation 禁命中率 0.500→0.200。详见 `ai-rag-doc/eval-assets/阶段1查询分档评测报告.md`

- **阶段 0：分层检索评测集 v2（评测先行）**：gold 从 24 条单文档扩到 124 条 / 17 文档，分 simple/multihop/negation/scope/table/code 六类；expected/forbidden 改用 `(item_id, chunk_no)` 唯一定位（解决跨文档序号冲突），`build_gold_v2.py` 校验全部标注为真实 chunk；新增 `run_eval_v2.py` 支持按类分层出分与 forbidden 排干扰校验；入库真 xlsx 表格与含代码文档作为表/代码评测素材。基线暴露可优化空间：multihop R@10 仅 0.633（证据召回不全）、negation 禁命中率 0.5（排干扰弱），table/code 已达天花板（不作阶段 2/3 门禁）。详见 `ai-rag-doc/eval-assets/评测基线报告-v2.md`

- **RAG 查询与文档能力演进路线图**：确立「评测先行 → 分档查询 → 表格/代码模态 → 成本可观测 → ABAC 轻量」六阶段顺序；明确差异化宣言（不做完整 KG / 完整 ABAC / 模型微调 / 横向铺开格式 / 存储式 parent-chunk）；沿用半年前 parent-chunk「不落地、用同节展开等价替代」的既有结论；详见 `ai-rag-doc/RAG查询与文档能力演进路线图.md`

- **任务中心数据可信化与失败运营**：任务列表进度改取阶段时间线的真实 `overall_progress`（不再按状态硬编码 0/50/100）；新增失败原因列与详情（错误码 + 脱敏后的真实异常）、重试次数、疑似卡住标记；统计卡片「失败」可点击直达失败列表；管理员可「忽略」失败任务（新状态 `ignored`，不再自动重试、不计入失败告警），忽略任务仍可手动重试；分页总数与 LIMIT 修复（此前未注册 MyBatis-Plus 分页插件导致 total 恒 0、pageSize 失效）

- **LLM/Agent 可观测埋点（为无缝接入 Langfuse 预铺）**：全链路走 OTel `gen_ai.*` 语义约定，默认 no-op、零新增三方依赖；Java（ASK 同步/流式、Chatbot Agent、检索链路、4 个工具）与 Python（LLM、Embedding、Rerank）均已埋点；复用现有 X-Trace-Id 做 Java/Python traceId 对齐（UUID→32hex，自定义串走 SHA-256），用户点赞/点踩映射为 Langfuse BOOLEAN score；prompt/completion 正文默认不上报（`capture-content` 独立开关）；将来接入只需打开 `RAG_OBSERVABILITY_*` 环境变量并填 OTLP endpoint，业务代码零改动。详见 `ai-rag-doc/LLM可观测埋点与Langfuse接入指南.md`
- **文档入库阶段时间线（trace）**：参考 WeKnora 的解析进度体验，Python Worker 在下载/解析/清洗/分块/向量化/索引/收尾各阶段主动上报事件，落库 `kb_task_stage`（按 task+stage 幂等，记录真实进度、阶段耗时与受控统计）；上传后弹出「上传任务」面板逐文件实时刷新，文档列表新增「进度」抽屉展示阶段时间线；超过 20 分钟无推进标记「疑似卡住」，失败时定位到具体阶段；阶段上报失败 best-effort 降级，不影响入库主流程
- **任务权限隔离**：全局任务中心（列表/统计/详情/重试/取消）收为管理员专属，非管理员菜单隐藏、路由拦截、后端 403 三重保护；普通用户改走文档维度进度接口，按创建人/所有者/团队成员校验归属，只返回标题/状态/进度/阶段统计，不暴露 fileId、payload、resultDetail
- **Chatbot 联网搜索**：新增第 4 个工具 `search_web`，可插拔多 Provider 架构（Tavily / SearXNG / Bing / Google CSE / DuckDuckGo / 智谱），引擎实例在「系统管理 → 联网搜索」页配置、测试连通、设默认，切换无需改配置文件或重启；API Key 用 AES-GCM 加密存储（`ENC:` 密文），不回显明文；未配置/网络不可达时优雅降级
- **Chatbot 跨会话长期记忆**：每轮对话后异步抽取稳定事实，语义向量（复用现有 embedding 配置）+ 关键词 + 新鲜度融合召回，注入 System Prompt；提供记忆增删查清接口与前端弹窗；不引入 mem0 / MemOS 等三方组件
- **文档身份与版本**：拆分 docKey（身份）与内容 hash（版本），支持多版本 chunk 共存、生效版本过滤、回滚；页面上传同库同内容幂等；API / Confluence / 飞书 / URL 接入使用外部 ID 作为 sourceRef
- **团队与鉴权**：团队邀请与成员管理、开放注册、模型归属；sa-token 会话与 sa-token 比较口径统一
- **多模态与解析**：PDF / PPT 结构化切分、slide-aware chunking、图片命中返回与源文件渲染、PyMuPDF 固化

### 修复

- 修复任务时区错乱：Python Worker 原用 `UTC_TIMESTAMP()` / `datetime.now(UTC)` 写 `started_at/finished_at/heartbeat_at/next_retry_time`，Java 与 DB 用本地时间，导致结束时间比创建时间早 8 小时、Java 超时补偿判断错乱；全链路统一为本地时间，并提供幂等迁移脚本 `V1.41.0__fix_task_timezone_and_ignored_status.sql` 修正历史数据
- 修复失败任务被无限重试：重试重置此前不递增 `retry_count`，使 `retry_count < max` 的自动重试判定失效、状态在 failed/pending/processing 间反复跳变；现在重试递增计数并清空错误与终态时间
- 修复任务失败原因是无信息量兜底文案（「请查看任务日志或重试」）的问题：真实异常摘要脱敏后上报（屏蔽 Bearer token / api_key / 密码），错误码与原因结构化落库并透出到前端
- 修复右上角用户名乱码：管理员 display-name 改用 `\uXXXX` 转义书写，避免 `.properties` 被按 ISO-8859-1 读取时中文被误读
- 修复 ASK 模式 LLM 调用被吞错误、`content()` + `chatResponse()` 双调用导致重复请求、token 不回填的问题；错误以中文提示透出到前端
- 修复 Spring AI `baseUrl` 重复拼接 `/v1` 导致 404（新增统一 normalizer）
- 修复 Chatbot 会话删除/重命名恒 403（`Long` 与 `String` 比较错误）
- 修复 SSE 工具调用异步线程丢失 userId 导致联网搜索误报「尚未配置」（改用 Spring AI `ToolContext` 传递）
- 修复联网搜索配置页取数少解一层导致一直转圈无数据
- 修复二进制 PDF / PPT 被按 UTF-8 解码乱码、上传撞唯一索引 500 等问题
- 修复文档进度查询在 `kb_item.latest_task_id` 未回填时恒为 pending 的问题（按 itemId 回退取最新任务）
- 修复 Python 多模态 Embedding 分支 `embeddings` 变量未定义导致 `NameError` 的问题

### 待办

- 补充 CI 工作流（编译、单测、SQL 迁移校验）
- 前端仓库补充 `AGENTS.md` 开发规范
- Chatbot 默认模型需在 `kb_model` 中配置（`glm-5.1` 当前缺失）；DuckDuckGo 等海外引擎在国内网络可能不可达，建议用 Tavily 或自建 SearXNG

## [0.1.0] - 2026-11-23

首个开源版本（初始版本号统一为 `0.1.0`，与 Java / Python / Web 三端声明一致）。

### 新增

- **知识库管理**：知识库创建、文件夹嵌套、成员与角色管理（owner / admin / member / readonly）
- **知识对象处理**：文档上传、解析、清洗、分片、标签、版本管理
- **检索能力**：向量检索、关键词检索、混合检索与 RRF 融合，支持多路召回与重排
- **问答能力**：基于知识库的检索增强问答，支持引用溯源与诊断快照
- **评测体系**：数据集、用例、评测任务与结果，支持答案质量评测与质量门禁
- **MCP 接入**：标准 MCP 协议，可被任意 LLM 客户端调用
- **企业级能力**：
  - 配额与容量治理（软限）
  - 内容安全扫描（PII / 凭据，默认关闭）
  - 保留期与自动归档（默认关闭）
  - 检索缓存与版本号精确失效（默认关闭）
  - 审计日志
- **部署方式**：Docker Compose 一键启动，或手工分模块启动

### 说明

- 权限模型为「身份层 → 团队层 → 知识库层」三层结构，不含多租户
- 登录采用 Sa-Token 会话 + 本地账号，账号由配置文件或环境变量注入

## 修复记录

### 2026-11-24

- 补齐缺失的核心建表脚本（`V1.0.0__init_core_schema.sql` 等 4 个基线脚本），
  修复从零建库后服务启动报 `Table doesn't exist` 的问题
- 统一 SQL 迁移的幂等写法，改用 `SET @ddl = IF(...)` + `PREPARE` 动态 SQL，
  避免 `docker-entrypoint-initdb.d` 以 `mysql < file` 执行时存储过程被分号截断
- 成员角色口径与 `MemberRole` 枚举对齐（`reader` → `readonly`）

### 2026-11-23

- 修正开箱可用性相关的路径与配置不一致：数据库名统一为 `rag_knowledge_base`、
  Vite 代理与 Nginx 反代补上 `context-path`、Python 回调地址同步修正
