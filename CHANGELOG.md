# 变更日志

本项目的所有重要变更都会记录在此文件。

格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，
版本号遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

## [Unreleased]

### 变更

- **个人空间菜单纠偏**：此前个人空间里用户角色恒为 owner，`viewMode` 只按角色判定 → 被当成团队视角，显示团队成员 / 能力接入 / 团队配置 / 内容审批 / 消息中心整套团队管理菜单，名实不符。且个人空间消息中心实际收不到任何消息（后端发消息仅内容审批流与扩容申请两处，均属协作场景）。现改为：个人空间只保留使用类菜单 5 项（工作台 / 会话 / 知识库 / FAQ 管理 / 模型配置），砍掉全部团队管理项；模型配置保留是因为后端模型按 teamId 作用域存储，个人用户填自带 Key 天然隔离、满足"自带 Key 不依赖中台试用额度"诉求。实现：`workbench.vue` 新增 `isPersonalSpace` 判定（个人空间 && 非平台视角），9 处 v-if 据此隐藏团队/审批/消息类菜单与铃铛，并在工作区新增个人空间专属「模型配置」入口。验证：Vite build 通过；Chrome CDP 实测——个人空间仅「工作区」一组 5 项、无消息铃铛，协作团队四组菜单完整不变，14 项断言全过。未提交 git。
- **Prompt 归属纠偏 + 团队侧菜单再梳理**：Prompt 模板此前挂在「团队配置」菜单下，但后端按知识库（kbId）绑定、只对单个库生效，本质是知识库级配置，名实不符。现将其从团队侧菜单移除，内嵌到「知识库详情」新增的「问答 Prompt」tab（传入 kbId 只管理该库模板/版本/激活）；旧 `/prompt/list` 路由保留兼容。同时按功能本质重排团队侧菜单：新增「能力接入」分组收纳数据源 / MCP 服务 / 接入应用 / Webhook（都是"对接外部系统"，此前散落在"团队"和"团队配置"里），「团队」分组只留团队成员，「团队配置」只留团队级资源设置（模型 / API Key / 额度 / 存储后端）。新分组沿用既有折叠与 localStorage 持久化逻辑。明确不引入 A/B test（企业 RAG 答错担责、评测体系未闭环，做 A/B 是本末倒置）。验证：Vite build 通过；Chrome CDP 真实点击——团队侧分组结构与折叠持久化正确、KB 详情 Prompt tab 内嵌正常、旧路由兼容。未提交 git。
- **动态配置改为可视化配置项目录**：原「动态配置」页是裸 key/value 输入框，且填的 key 没有任何业务读取、受默认关闭的热更新总闸拦截，实际不可用。现改为列出系统所有真正支持"页面改、即时生效"的配置项（当前为多模态问答 3 项），按类型渲染控件（布尔用开关、数值用带范围输入框），显示名称/说明/当前值/配置文件默认值/是否覆盖；后端新增 `DynamicConfigCatalogService` 注册目录 + 白名单/类型/范围校验，走 setSwitch（不受总闸限制、开箱即用）。新增 `GET/PUT /rag/system/config-items`（仅平台管理员）。
- **侧边栏菜单分组支持展开/收拢**：`workbench.vue` 的 8 个分组标题（工作区/我的·团队/团队配置/资源与配额/监控分析/系统与安全/评测体系/运维工具）改为可点击折叠头，带箭头指示；展开状态按 key 存 localStorage（`wb-nav-group-state`），默认全展开。侧栏收窄为图标模式时忽略折叠、始终显示全部图标。
- **PDF 版面增强默认开启 + 乱码页过滤**：`ENABLE_PDF_LAYOUT` 默认值由 `false` 改为 `true`，隐藏文本过滤（防注入）与多栏阅读顺序开箱即用；异常仍回退原始文本，排障可用 `ENABLE_PDF_LAYOUT=false` 显式关闭。另补 Onyx 式 private-use 乱码页丢弃：字体无 Unicode map 时整页文本按多 token 计且检索永远匹配不到，按页统计 private-use 占比超过阈值（默认 0.5）即丢弃正文、走 OCR/占位符链路；`RAG_PDF_DROP_UNMAPPED_GLYPH_TEXT=false` 可关。同步 `.env.example`、`docs/extension-guide.md` 与 README 表述。
- **README「检索与问答实现」章节去实现细节**：该章原写满内部实现参数（五路召回各自权重、多路命中加分、融合归一化与 RRF k 值、查询分档轮次上限、新鲜度五档预设半衰期表与衰减公式、切分置信度阈值与降级规则、证据支撑度三项权重、拒答阈值、内部类名等），不适合放在面向使用者的 README。现整章改为只讲"支持什么能力、实现什么效果"，各小节收敛为一段能力描述；同时清掉企业级能力表与对比表里的实现指纹（哨兵 `-1`、`5 分钟` token、`ENC:v2`、模型探活端点 `/models` 与 `/v1`）。被删的具体参数不丢弃，迁至 `ai-rag-doc/RAG检索与问答链路详细设计文档.md` §20 归档；该内部文档不进开源镜像。
- **能力对比表逐项校准（避免把竞品有的写成没有）**：逐家核对官方 README / 文档 / 源码后修正——Onyx 引用溯源原标 `—`（错，官方 docs 明确 "Every answer cites its sources" / numbered citations / Sources 面板）改为"编号引用 + Sources 面板"；Onyx 评测补"官方 benchmark"；WeKnora 评测原 `—` 改"端到端评测（召回 / BLEU / ROUGE）"、可观测补"解析时间线 + 任务看板"、父子块分块、SSRF 白名单出站、scoped API Key + 限流、资源级 ownership 均补上；Dify 评测原 `—` 改"日志标注、数据集评测"、引用归因、父子块检索、API Key 管理均补上；RAGFlow 检索后校正/引用/评测/API Key 管理/文件级控制按官方文档补齐。格式数按源码实数更正：我方 38 种扩展名（`parser_service.py`）、WeKnora 36 种（`import_filetypes.go`），不再写"44 种对齐"。「—」图例改为"仅指公开资料未见明确等价能力，不代表技术上做不到"。对拿不准的格子（如 Onyx 时间衰减只有第三方资料）保持 `—` 不夸大竞品。

- **菜单信息架构重构（按人类使用习惯重排）**：原「运维面板」是杂物抽屉（只读分析+配置+危险操作+审批混在一起），且存储额度被塞进「策略概览」难找。按"人找东西的心智"重排三种视角菜单，路由 URL 不变为原则（旧入口保留兼容）。平台侧拆为 5 组：资源与配额（团队存储额度/扩容申请/试用模型池）、监控分析（检索分析/反馈运营/任务中心）、系统与安全（动态配置/联网搜索/操作审计）、评测体系、运维工具（保留期策略/链路排障/重建索引，危险操作隔离）。团队侧「团队管理」改名「团队配置」，存储后端从团队列表弹窗提升为独立菜单。检索质量与搜索统计合并为「检索分析」页（概览指标+无结果词两 tab）。实现：`router.js` 新增 6 个平台路由复用 `ops.vue` 并通过 `meta.tab` 只渲染对应面板（solo 模式隐藏 tab 栏，watch fixedTab 防止组件复用空白）+ 检索分析页 + 团队存储后端页；`workbench.vue`/`main.vue` 两套布局同步重排。验证：Vite build 通过、8 个新路由全部返回 200。改动未提交 git。

### 新增

- **团队存储额度扩容申请（轻量留痕，非审批流）**：额度扩充是低频 + 高上下文的成本决策，不做多级审批/自动扩容/接入现有审批工作台，决策仍交给人（联系中台负责人），系统只负责过程可追溯。团队侧 `admin/quota.vue` 加「申请扩容」弹窗（期望额度 GB + 选填原因）与「我的扩容申请」历史表；平台侧 `platform/ops.vue` 新增「扩容申请」tab（待处理/全部/已批准/已驳回筛选，批准/驳回）。后端新增 `sys_team_storage_quota_request` 表（V1.78.0 迁移，Flyway 未启用需手工执行），`TeamQuotaRequestUseCase` 实现提交（越权校验 `canAccessTeam` + 排除个人空间 + 额度需大于当前 + 同团队 PENDING 去重）、列表/我的申请、批准（直接改团队额度即时生效，可用 `grantedBytes` 覆盖）、驳回（记原因不改额度）；接口 `POST /rag/system/quota-request`、`GET .../quota-request/my`、`GET .../quota-requests`、`POST .../quota-request/{id}/approve|reject`。复用站内信：提交通知平台管理员（`sys_user.is_platform_admin=1`，配置 admin id=0 不在表内故跳过属预期降级）、结果通知申请人。验证：Java 编译/Maven package 通过、Vite build 通过；端到端 admin/lisi/wangwu 实测提交→重复拦截(400)→申请历史→admin 列表→批准改额度(10G→20G 落库+customized=true)→重复批准拦截(400)→驳回(额度不变)→站内信送达(approved/rejected 两条)，非管理员查全列表 403；测试数据已清空。改动未提交 git。
- **修复：Chatbot 回答中的 Markdown 未渲染 + 过程旁白混入正文**：此前前端 `views/chat/index.vue` 与 `components/ChatWidget.vue` 各有一份手写正则 `renderMarkdown`，只支持代码块/行内代码/粗体/斜体/链接/换行，LLM 回答里常见的标题(`##`)、表格(`|…|`)、引用块(`>`)、有序/无序列表、分隔线(`---`) 全部以原始符号漏出，看起来像"返回了 markdown 字符"。改为引入 `markdown-it` + `dompurify`，抽公共 `src/utils/markdown.js` 统一渲染（`html:false` 关闭原生 HTML + DOMPurify 白名单二次净化防 XSS，外链自动 `target=_blank`/`noopener`，`breaks:true` 保留视觉换行），两组件删掉内联实现改为 import；配套补 `.message-content` 下 h1–h6/p/ul/ol/li/blockquote/hr/table/th/td 的 `:deep` 样式（表格可横向滚动）。**注意**：返回 markdown 本身是标准 RAG 输出，未改提示词去禁用 markdown；只优化了 `ChatbotAgent.SYSTEM_PROMPT`【通用规则】增一条——禁止输出"我来检索/让我继续检索/再补几个细节"这类工具调用过程旁白，只给最终答案。验证：markdown-it 渲染实测标题/表格/引用/列表/分隔线/行内代码全通过、DOMPurify 净化为标准用法，Vite 构建通过（`BUILD_EXIT=0`）。未提交 git。
- **修复：切片预览页无法返回上一级**：`chunk/preview.vue` 此前唯一的返回途径是面包屑链接，视觉上不明显、窄屏易被挤掉。新增显眼的"← 返回上一级"按钮（面包屑与按钮两端对齐），`goBack()` 优先 `router.back()` 回到实际来路、无历史时兜底 `router.push('/kb/:kbId/items')`。仅前端改动，Vite 构建通过。
- **修复：切片管理长内容溢出卡片**：`chunk/preview.vue` 折叠面板头部的切片摘要虽有 `text-overflow: ellipsis`，但作为 flex 子项缺少 `min-width: 0`（默认 `min-width:auto` 被长文本撑开），省略号失效并把右侧 tokens/历史/编辑/删除挤出容器；同时展开态正文 `.chunk-text` 无样式，无空格的长英文串/URL 会撑破卡片。修复：给 `.chunk-preview` 补 `min-width: 0`（省略号生效），用 `:deep(.ant-collapse-header-text)` 约束 collapse 头部容器宽度，`.chunk-idx`/`.chunk-tokens`/`.chunk-actions` 加 `flex-shrink: 0` 防挤压，`.chunk-text` 补 `white-space: pre-wrap` + `word-break: break-word` + `overflow-wrap: anywhere` 保证长文本/URL 折行。纯样式改动，Vite 构建验证通过。
- **修复：建库弹窗"归属团队"下拉不再出现个人空间**：注册时自动生成的个人空间（`teamCode` 前缀 `personal-`）私有、不可拉人，不是协作团队，不能作为团队知识库的归属；此前 `kb/list.vue` 的 `ownedTeams` 只按 owner 过滤，把个人空间也列进了"归属团队"下拉。前端：`ownedTeams` 排除个人空间（口径同 `team/list.vue`/`workbench.vue`），`openCreate`/`onKbTypeChange` 的"默认选当前空间"也跳过个人空间（避免选中被隐藏项），下拉加空态提示"如需团队协作请先创建团队"。后端 fail-closed：`TeamDomainService` 新增 `isPersonalTeamById(Long)`，`KnowledgeBaseDomainService.create()` 团队库分支拒绝以个人空间为归属（防绕过前端直接传 personal teamId）；`KnowledgeBaseDomainServiceTest` 新增 1 例归属回归。验证：vite build 通过、Java 主源码 compile 通过（test-compile 阶段撞并行会话改的其他测试类报错，与本改动无关），新 jar 已重建并由 8080 服务加载。
- **AI 问答支持图文问答（两种模式，走 ask 链路）**：新增多图入参 `images: List<ImageInput>`（`imageBase64` 单图向后兼容），放开 `query` 必填（文字/图片至少一个）；两种模式共用一条管线两个开关——`image_only` 只看图不查库（强制 `chatMode`、答案显著标注"未检索知识库"）、`ocr_rag`（默认）经新增 Python `POST /internal/search/ocr` 多图并发 OCR 复用入库侧 `vision_ocr.call_vision`（`No text content.` 归一为空、单图失败 fail-soft），OCR 文字并入 query 同时过提示词注入护栏、参与检索与 LLM 生成（避免表格/公式只走检索而丢失）。`MultimodalImageSupport.resolveAll()` 支持多图（≤9 张、单张 ≤20MB），`AskUseCase` 非流式/流式/主备切换三处统一 `Media[]` 注入；视觉模型配置来自 `modelDomainService.listByType("multimodal")` + `apiKeyResolver.resolve()` 明文（与 rewrite/rerank 传 `model_params` 同模式）。新增 `POST /rag/ask/stream`（GET 版保留兼容但无法传图）。前端 `views/chat/index.vue` 加"图文问答"开关+多图上传+模式单选，走 POST 流端点、复用既有 SSE 解析。**边界收敛**：按调用方分流（程序走 ask、Web 文字聊天走 chatbot、Web 传图走 ask），不让用户切接口——两接口共用会话表但按 `scope_search_type` 隔离，切模式历史会断；图文问答支持 ask 侧轻量多轮但图片不落历史（第 2 轮需重新带图），与 chatbot 会话隔离。本轮不碰 queryMode(含 EXPERT/L3)/intent/searchMode 三个检索调优维度及 `/rag/qa`(AI-to-AI 队列)。验证：Java 全模块编译 + `MultimodalImageSupportTest` 9 例通过、Python `test_query_ocr` 3 例通过、Vite 构建通过。详见 `ai-rag-doc/ask与chatbot分层整合架构设计.md` §4.3、`docs/http-api.md` §3.2/§3.2.1。**能力开关页面化**：`rag.ask.multimodal-enabled`/`multimodal-max-images`/`multimodal-max-bytes` 不再是纯配置文件项——新增 `DynamicConfigService` 页面开关读写方法（独立于默认关闭的热更新总闸，Redis 优先、失败降级本地），`MultimodalImageSupport` 改为开关优先、配置文件值兜底；新增 `GET/POST /rag/system/qa-settings`（管理员可写、key 白名单）与前端 chat 页"问答设置"面板（管理员可见，展示生效值/配置默认/是否已覆盖）。不配页面开关时行为与上轮一致，向后兼容。
- **修正：全局任务中心保持平台管理员专属（团队管理员不可访问）**：上一条"管理菜单/接口权限对齐"把任务中心门禁也一并从 `isAdmin()` 改成了 `isTeamAdmin()`，属判断失误——`TaskEntity` 无 teamId、`selectPageByFilter`/`countByStatus` 查询与统计均为全平台维度，让团队 Owner 进入即看到所有团队的任务（含 itemId、错误详情、阶段进度），是跨团队数据泄露。本轮收回：`TaskController` 的 `stages()` 与 `requireAdmin()` 改回 `PermissionHelper.isPlatformAdmin()`（文案同步为"仅平台管理员"）；前端新增比 `requiresAdmin` 更严格的路由 meta `requiresPlatformAdmin`，守卫对非平台管理员拦截跳 `/portal`；`layout/workbench.vue` 删除"团队管理"分组里的任务中心入口（"平台运营"分组保留，该视角仅平台管理员可切）；`layout/main.vue` 任务中心菜单单独用 `isPlatformAdmin` 口径，与其他团队级管理菜单的 `isAdmin` 解耦。其余团队级管理接口（Webhook/Prompt/评测/反馈等）的权限对齐不受影响。教训：全局运维视图（无团队隔离字段）不可随团队级管理接口一起放开。
- **管理菜单/接口权限对齐：团队 Owner 不再报"仅管理员可操作"**：此前一批管理接口用最窄的 `PermissionHelper.isAdmin()`（只认平台 `role=admin`）做门禁，团队 Owner（`role=user`、`teamRole=owner`）点击任务中心/评测/反馈/审计/结构化授权/Webhook/Prompt/授权审批/身份映射/可观测等菜单时报 403"仅管理员可操作"，与前端路由守卫 `isTeamManagerRole()`（owner/admin 放行）及工作台入口口径不一致。统一将这些**功能门禁**改为项目既有的 `isTeamAdmin()`（团队 owner/admin + 平台超管 + 旧 admin 放行，普通成员仍拦）：涉及 Controller `StructuredSourceGrant`/`Eval`/`Feedback`/`Webhook`/`Task`（原 `identityProvider.isAdmin`）/`AclReview`/`AclChangeApproval`/`ExternalIdentityMap`/`Prompt`/`System`/`AuditLog`（2 处，超管审计 `isPlatformAdmin` 保留）/`DataSource`/`UnifiedObservability`，UseCase `LifecycleReviewUseCase.assignSteward`/`AnswerReviewUseCase`。前端 `layout/main.vue` 侧边栏 `isAdmin` 从 `user.role==="admin"` 改为同口径（平台管理员 或 团队 owner/admin）。**边界保持不变**：平台超管专属接口（试用模型池 `TrialModelController`、`AuditLog` 超管审计、`ApiKeyController` 的 scope 判定）仍用 `isPlatformAdmin()`；资源级归属校验（条目 owner/steward 才能分享/导入覆盖）不动，避免团队 Owner 操作他人条目。注：`isAdmin()` 本身不改（仍用于数据隔离：`getAccessibleTeamIds` 等 admin 返回不限团队），否则越权。

- **所有"添加模型"入口支持保存前测试可用性**：此前只有列表行可对已落库模型按 id 测连通（`ModelConnectionTester` 按 llm/embedding/reranker/file_processing 分派），新增模型弹窗填表阶段无法自证可用。新增 `ModelTestRequest` DTO + `ModelDomainService.testConnectionDirect()`：临时参数组装成不落库的临时实体，复用同一套 tester 分派，明文 API Key 仅用于本次请求、不经 ApiKeyResolver、不落库不入日志；抽取公共 `dispatchTest()` 供按 id 与临时参数两条路径共用。`ModelController POST /rag/models/test`（登录用户）、`TrialModelController POST /rag/trial/models/test`（平台管理员）两个端点；前端团队模型弹窗 `admin/models.vue` 与平台试用模型弹窗 `platform/trial-models.vue` 各加"测试模型是否可用"按钮（校验必填、编辑态旧 key 不回显需重输、展示耗时/维度/失败原因，失败不阻断保存）。`ModelDomainServiceTest` 新增 3 例（明文直传不 resolve/不落库、必填校验、不支持类型失败）。
- **知识库权限归属模型重构（V2.0）：个人空间=个人团队，权限来源单一化**：纠正早期把 WeKnora（一切属 tenant、角色继承）与 FastGPT（个人/团队空间分离）混用导致的归属混乱（在团队里建个人库、在别人团队里建自己的库、前端 `kbType`+`teamId` 任意组合）。新模型：底层统一 WeKnora 团队 RBAC、表层保留双空间呈现——个人知识库的 `team_id` 后端强制绑定 `sys_user.team_id`（注册时创建的个人团队，稳定不随切换工作空间改写），忽略前端传参、owner 恒为本人；团队库排除个人空间 id + 成员校验。**移除**上一轮写歪的 `TeamKbPermissionPolicyService` + 团队级 `kbPermissions` 配置（与团队角色形成两套权限来源）——改/删/配置/成员管理统一走 `TeamAuthorizationService.isAdminPlus` 单一 guard（owner 本人或团队 ADMIN+，跨系统兼容）。前端 `kb/list.vue` 改"归属空间"下拉、团队下拉过滤 `personal-` 前缀团队。新增 `V1.69.0` 幂等迁移脚本回填存量个人库 `team_id`（孤儿库不猜测、列出人工处置）。`KnowledgeBaseDomainServiceTest` 新增 3 例归属回归（个人库强制落个人空间 / 无个人空间拒绝 / 团队库拒绝个人空间），10 例全绿；前端 SFC 编译通过。规范文档 `知识库操作权限规范.md` 升 V2.0 完全替代 V1.x，已挂总索引。
- **Agent 化阶段 0/1：门禁接 CI + Chatbot Prompt 正名**：CI 接线——GitHub Actions java job 新增 `Security regression gate`（8 类 73 例越权用例，fail-closed）与 `Eval gate (remote, configured)`（需配仓库变量 `RAG_EVAL_BASE_URL`/`RAG_EVAL_TASK_ID`，未配置时输出 notice 跳过而非伪造通过）；python job 新增 eval-kit 契约测试 7 例。GitLab java 配置新增独立 `gate` stage（原 `test` job 带 `allow_failure: true`，门禁不能挂它）。Prompt——`ChatbotAgent.SYSTEM_PROMPT` 改为通用知识 Agent 定位，三类任务平权（知识库/平台帮助/联网），明确「按问题性质选工具、不是平台客服」，补「知识库与互联网冲突时以知识库为准」；工具描述与槽位规则未弱化。**前端入口核实修正**：初版曾在 `ChatWidget.vue` 欢迎区补 4 条快捷提问，核查后确认 `ChatFloatingBtn.vue` + `ChatWidget.vue` 浮窗链已无任何布局挂载（源码零引用、`open-chat` 事件无发送方），属孤儿死代码，该改动已回滚；两组件加 `@deprecated` 标注留档。引导实际补在真正在用的 `/chat` 路由 `views/chat/index.vue`：欢迎区文案对齐正名口径、补第 4 条联网类快捷提问（点击填入、用户确认再发）。文档口径同步：`RAG智能聊天机器人（Chatbot）设计方案.md` V1.3→V1.4、`RAG平台功能实现状态详细清单.md`、`RAG能力矩阵与分期落地清单.md`、`ask与chatbot分层整合架构设计.md`、`Agent化与蓝图P2执行计划.md` 中的浮窗描述统一改为「已废弃 / 当前用 `/chat` 全页会话」。验证：越权门禁本地 73/73 全绿（首遍遇 Windows 瞬时 class 文件锁，无关测试类写入失败，重跑通过；非用例失败）；Java 主源码编译通过，三个 Vue SFC 解析 + 模板编译通过。详见 `ai-rag-doc/Agent化与蓝图P2执行计划.md` 与 `ai-rag-doc/ask与chatbot分层整合架构设计.md` §9。
- **模型配置统一由页面(kb_model)提供，移除配置文件 LLM/Embedding/Rerank 端点**：模型（Embedding/Rerank/LLM）此前在 `.env` 与 Python 配置文件重复配置，与 Web「系统管理→模型管理」页面的 `kb_model` 表形成双源，且 Python 启动强探活 Embedding 配置导致"页面已配模型、启动仍报错"的反复问题。本次彻底改为单源：四个 `.env*` 删除全部 `EMBEDDING/RERANK/LLM_API_URL|API_KEY|MODEL` 项；Python `main.py` 移除启动期模型探活（不再因模型缺失拒绝启动或产生 degraded 噪声）；`config.py` 模型字段保留占位默认值仅为类型契约，不再读环境变量；`EmbeddingClient.embed`/`RerankClient.rerank` 支持运行时 `knowledge_base_config` 覆盖 api_url/api_key；route/hyde/multihop 接口契约新增 `model_params`（未传则 Python 保守降级；Java 侧目前仅 rerank 与相似度探针下发，route/hyde/multihop 尚未下发，见本条未闭环项），单测同步改为经 model_params 注入。入库侧 Java `KnowledgeItemDomainService.buildTaskPayload` 新增 `embeddingConfig`（从 KB ext_attrs.embeddingModel → kb_model 查表 + ApiKeyResolver 解密，随任务下发给 Python 向量化）。验证：Python 启动日志仅剩 5 个基础设施 ready、无模型探活；上传新文档 payload 含完整 embeddingConfig（model/apiUrl/apiKey 来自 DB），检索以 score=1.0 命中证明向量化生效；Python 全量单测 490 passed / 0 failed；Java 编译通过；冒烟 14 PASS、上传 E2E 21 PASS、意图路由 E2E 17 PASS。新增 `ai-rag-doc/eval-assets/smoke/upload_e2e_test.py`、`intent_routing_e2e.py`、`上传与意图路由E2E测试报告.md`。**既有问题（非本次引入）**：ASK 仍报 `At least one credential source must be specified`，根因是 Java 侧 ApiKeyResolver 对 llm 模型 api_key_ref 的解密/凭证传递，改动前即存在，需另行处理。
- **审批前置化 V2：预审扫描 + 审批与入库解耦 + 全链路可溯源**：文档上传后先做零 token 预审（`DocumentPreScanService`：乱码/空内容/低质/重复行；100% 重复由 contentHash 幂等硬卡，管理员同样不豁免；L3 向量相似已实现为影子模式、默认关闭）。新增 `ScanVerdict` 与 `kb_item_scan_report`，判态统一走 `TeamReviewPolicyService.resolveInitialStatus(teamId, verdict)`：团队开关 ON 一律人工审批，OFF 且 CLEAN 自动放行，OFF 且 SUSPICIOUS 强制审批；管理员不豁免重复硬卡，其他扫描问题本人确认后责任自负并写 `scan_confirm_continue` 审计。新增 `ReviewStatus.APPROVED_PENDING_INDEX`：审批 CAS 先到「已批准待入库」，不直接 `published`；只有 `published` 可检索，未审内容不建任务、不调 Python、不消耗 embedding token。审批通过后 `enqueueIngestForItem()` 下发入库；`kb_item.created_by/owner_id`、`admin_bypass`、`scan_confirm_continue`、审批审计与扫描报告共同构成可溯源链。新增 `GET/POST /rag/review/{itemId}/scan-report|confirm-scan` 后端接口。文档同步修正配置分层、环境变量清单、Java↔Python 内部协议、审批设计与功能状态清单。**按当前代码如实标注的未闭环项**：入库成功回调在 `KnowledgeItemDomainService.syncItemStatus()` 中以 CAS 直接落 `approved_pending_index -> published`，未复用 `LifecycleReviewService.markIngestSucceeded()`（两处入口语义一致、实现重复，后续收口）；手动文本录入仍无条件触发入库；route/hyde/multihop 的 Java gateway 尚未下发 `model_params`。**本轮后续已补齐**：方案乙确认卡、审批弹窗扫描报告、L3 影子模式、悬挂态补偿、ADR 与全量 E2E（详见 `ADR-审批入库解耦与预审确认.md` 与 smoke 报告）。
- **§12 统一意图路由 chat/kb/web（已编码，默认关闭不上线）**：扩展 `/internal/search/route` 增加 `mode=intent` 三分类（未新建第二套网关），调用方显式 `intent` 优先且跳过 LLM 判定；判档前移到用例层、在缓存键计算之前完成，意图档位进 `SearchParamsSnapshot` 缓存键（防 chat/web 污染 kb 缓存）。chat 短路跳过检索、web 复用 `WebSearchFacade.searchStructured()` 既有 Provider 无结果回退 kb、kb 走原链路再分 L0/L1/L2/L3；web 与 EXPERT 互斥（强制 `queryMode=AUTO`）；判档失败/未配置/非法档位一律保守回 kb，绝不变空结果。新增 `SearchIntent` 枚举、`IntentRoutingService` 编排、`PythonServiceGateway.routeIntent()`，响应经 `intent`/`intentSource` 回显；`rag.search.enable-intent-routing` 默认 false。**不上线**：§12.4 启动门槛未全部满足（L3 Phase 3 评测 reference Hit@10=0.750<0.8；意图分类 LLM 实测门禁待跑；误判代价框架待实测；无默认开收益证据）。新增 24 条三类+边界评测集 `gold-intent-routing.json` 与 `eval_intent_routing.py`（规则基线 accuracy 0.708，说明正则不足以替代 LLM，正式门禁须 `--mode llm` 实测）；Java `IntentRoutingServiceTest`/`SearchParamsSnapshotIntentTest` 与 Python 三分类单测通过。详见 `RAG专家模式（Agentic证据追链检索）设计方案.md` V1.3 §12.6 与 `ai-rag-doc/eval-assets/统一意图路由评测报告.md`。
- **阶段 3：代码检索模态选择**：新增 `CodeQueryRouter`（纯函数、零 LLM）按查询形态选路——符号/标识符/文件路径/代码片段 → `keyword`（BM25，标点归一化避免整串不命中），自然语言 → `vector`，混合 → `hybrid`+Rerank；`rag.search.code-routing.enabled` 默认关闭，显式 `searchMode`/意图预设优先，路由形态回显到 `routeReason` 与 trace。新增 6 Code→Code + 4 NL→Code 真实 chunk 评测集，A/B 两组 Hit/R/MRR/nDCG 均 1.000 零退化，P95 增量 +604.9ms < 3s。`CodeQueryRouterTest` 通过。详见 `ai-rag-doc/eval-assets/阶段3代码检索选路评测报告.md`。
- **阶段 2 第二批：表格深水区补齐**：`excel_table.py` 新增单元格三层信息（`raw/display/type/unit/ref`）、公式表达式与缓存值（双工作簿读取，公式视图失败降级）、行类型标注（data/subtotal/total/note）、复杂度路由（header_depth × merge_density → structured/flat）、多层列头向上拼接（`2025年_销售额_一季度`），文本视图每行带 `[ref:Sheet!A1]`。Java `AnswerCitationVO` 增 `cellRef`，`AskUseCase` 从 snippet 提取并写入 provenance descriptor，单元格级 citation 贯通 API。Python 98 条解析/入库测试 + Java `AskCellRefExtractionTest` 通过。
- **专家模式 L3 Phase 3 评测门禁**：新增 `ai-rag-doc/eval-assets/build_gold_expert.py`（8 条 reference + 3 条负例，全部经真实 chunk 校验）、`compare_eval_ab.py`（A/B 报告与门槛判定）；`run_eval_v2.py` 补 P95 / queryRoute 采集。A/B 结果：AUTO 与 EXPERT 在 reference 集 Hit@10/R@10 均为 0.750，EXPERT 无可复测增益、reference Hit@10 未达 0.8 门槛，**按评测纪律保持默认关闭、不上线灰度**。详见 `ai-rag-doc/eval-assets/专家模式评测报告.md` 与设计方案 V1.2。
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

- 修复"内容审批"菜单每次进入必报"请指定团队或知识库"：根因是 `review/pending.vue` 的 `onMounted` 并行调用 `loadOptions()` 与 `fetchList()`，列表请求在团队/知识库筛选都没选、选项还没加载时发出。后端该报错是防越权的 fail-closed 校验（非平台超管必须指定 scope 才能做 ADMIN+ 判定），不能删。改为前端兜底：`loadOptions()` 算出默认可管理团队（非超管取第一个 myRole=admin/owner 的团队，超管不设、保持查全部），`fetchList()` 在无条件时用默认团队补上（覆盖刷新/切 tab/分页），无任何可管理团队则显示空态不发请求。
- 修复试用模型池加 embedding 报"code 已存在"却查不到记录：`kb_model` 唯一键 `uk_kb_model_scope_code(team_id,user_id,model_code)` 不含 `source`，而 trial 模型写死 `(0,0)`，与历史 team 模型的 `(0,0)` 记录共用命名空间——加 trial 模型时被 team 池同名 code 拦下（表现：新增报重复、列表只剩第一次加的模型）。新增 `V1.71.0__trial_model_code_scope_by_source.sql` 把唯一键改为 `(team_id,user_id,source,model_code)`；`createTrial` 查重改用 `findByCodeInScopeAndSource` 带 `source=trial`；团队模型 `create()` 查重本就按 team scope 隔离（不同团队可同名），不受影响。`ModelDomainServiceTest` 新增 2 例（trial/team 同名共存、trial 同池同名仍拒绝），12/12 通过；DB 实测三场景（团队 A/团队 B/试用池各配同名 code）全部共存。**注意**：本地库无 flyway 历史表，DDL 已手工执行生效；生产升级需确保无 `(team_id,user_id,source,model_code)` 重复数据（脚本注释写明）。
- 修复 V2 审批中间态落库 500：`kb_item.review_status` 在 V1.44.0 建为 `varchar(20)`，无法容纳新增的 `approved_pending_index`（21 字符），MySQL 严格模式下审批通过 / 管理员确认继续写中间态时报 DataError（E2E 实测 500，条目停在 `in_review`）。新增 `V1.66.0__widen_item_review_status.sql` 扩列至 `varchar(32)` 并同步 COMMENT，幂等可重复执行；修复后方案乙 E2E 从 14 PASS / 2 FAIL 变为 16 PASS / 0 FAIL。
- 修复版本比对两处 bug（V1.24）：①`DocumentPreScanService` / `ItemVersionProbe` 的版本正则 `v?` 前缀可选且允许纯整数，误把标题里的 `E2E`/`ISO9001`/`abcd1234` 数字当版本号剥掉，LIKE 预筛与归一化双双失效、命中不了同库其他版本；收紧为「显式 v/version 前缀 + 数字」或「独立小数点版本」两类并加负向 lookaround，新增 `ignoresEmbeddedDigitsAsVersion` 回归单测。②E2E 版本用例 v1/v2 内容相同触发内容 hash 幂等复用旧条目、跳过预审，已改为不同内容。修复后方案乙 E2E 达 19 PASS / 0 FAIL（版本比对命中 `other_version_exists` warning，suspicious 需确认、不硬卡）。
- 修复专家模式线索抽取饥饿问题：查询中的标识符/版本号原先最多可占满 8 条线索配额，导致证据里的书名号/引用线索被挤掉；现在精确项最多 3 条、引用线索预留 3 条，`ExpertEvidenceChainTest` 通过。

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
