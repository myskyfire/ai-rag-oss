# 知源（AI-RAG）使用指南

这套文档只回答一件事：**打开系统页面之后，怎么把活干完。**
每一篇都对应界面上的一个地方，讲它解决什么问题、字段是什么意思、按钮点下去会发生什么，并在相关环节互相跳转。

> 这里不包含 API 调用说明。需要对接接口、接 MCP、写脚本的，请走 [对外 API 总览](../external-api.md) 与 [HTTP API 参考](../http-api.md)；部署与运维请走 [环境配置与运维手册](../deployment-and-operations.md)。

---

## 按任务找文档

| 我想做的事 | 从哪里开始 |
|---|---|
| 刚拿到账号，想先弄清系统是干什么的 | [认识知源](getting-started/01-introduction.md) |
| 登录、注册、不知道登录完会进哪个页面 | [登录、注册与身份分流](getting-started/02-login-and-roles.md) |
| 菜单太多，找不到功能在哪 | [界面导航与工作空间切换](getting-started/03-navigation.md) |
| 先试一次提问，看看回答长什么样 | [第一次问答](getting-started/04-first-qa.md) |
| 手里有文档，想让它变成能被问到的东西 | [第一次建库并导入文档](getting-started/05-first-kb.md) |
| 日常问问题、看引用、看图片、管记忆 | [会话问答](workspace/01-chat.md) |
| 我是普通成员，想找制度和资料 | [知识门户](workspace/02-portal.md) |
| 我是管理员，要审上传、审删除、审授权 | [内容审批](workspace/03-review.md) |
| 维护标准问答对，做导入导出 | [FAQ 管理](workspace/04-faq.md) |
| 建团队、拉人、设审批、配存储 | [团队与成员](workspace/06-team.md) · [存储后端](workspace/07-storage-backend.md) |
| 建知识库、配置模型与检索策略 | [知识库列表与新建](knowledge/01-kb-list.md) · [知识库配置](knowledge/02-kb-settings.md) |
| 传文档、看处理进度、重传、回滚版本 | [文档列表与文档操作](knowledge/03-documents.md) · [文档导入](knowledge/04-import.md) |
| 看切片切得对不对、改一改、回滚 | [切片预览与版本](knowledge/06-chunks.md) |
| 验证检索效果、调权重和阈值 | [检索测试](knowledge/08-search-test.md) |
| 配模型、发 API Key、管用量 | [模型配置](operations/01-models.md) · [API Key 与接入应用](operations/02-keys-and-apps.md) · [额度与用量](operations/05-quota-usage.md) |
| 同步飞书 / Confluence / 网页到知识库 | [数据源](operations/03-datasource.md) |
| 接外部 MCP 工具、配 Webhook 回调、管 Prompt 模板 | [MCP 服务、Webhook 与 Prompt 模板](operations/04-mcp-webhook-prompt.md) |
| 平台管理员看全局、处理工单、排障 | [平台运营](operations/06-platform.md) |
| 跑评测、设质量门禁、做参数微调 | [评测体系](operations/07-evaluation.md) |
| 报错、没权限、导出乱码、找不到按钮 | [常见问题与权限速查](faq.md) |

---

## 阅读路径

**刚上手（建议按顺序读 4 篇，约 15 分钟）**

1. [认识知源](getting-started/01-introduction.md) —— 弄清三个概念：知识库、文档、会话
2. [登录、注册与身份分流](getting-started/02-login-and-roles.md) —— 登录后为什么会被带到不同首页
3. [界面导航与工作空间切换](getting-started/03-navigation.md) —— 侧边栏每个分组在管什么
4. [第一次问答](getting-started/04-first-qa.md) → [第一次建库并导入文档](getting-started/05-first-kb.md)

**我是普通成员**：[知识门户](workspace/02-portal.md) → [会话问答](workspace/01-chat.md) → [检索测试](knowledge/08-search-test.md)

**我是团队管理员**（按顺序走一遍就能把团队搭起来）：
[团队与成员](workspace/06-team.md) → [模型配置](operations/01-models.md) → [知识库列表与新建](knowledge/01-kb-list.md) → [知识库配置](knowledge/02-kb-settings.md) → [文档导入](knowledge/04-import.md) → [内容审批](workspace/03-review.md) → [成员管理](knowledge/07-members.md)

**我是平台管理员**：[平台运营](operations/06-platform.md) → [评测体系](operations/07-evaluation.md) → [操作审计](operations/06-platform.md#操作审计)

---

## 文档清单

### 入门（getting-started/）

| 文档 | 内容 |
|---|---|
| [认识知源](getting-started/01-introduction.md) | 系统定位、核心概念、三种角色能看到什么 |
| [登录、注册与身份分流](getting-started/02-login-and-roles.md) | 登录页、注册页、登录后落到哪个首页 |
| [界面导航与工作空间切换](getting-started/03-navigation.md) | 侧边栏分组、顶栏、个人空间与协作团队 |
| [第一次问答](getting-started/04-first-qa.md) | 从提问到读懂回答里的引用 |
| [第一次建库并导入文档](getting-started/05-first-kb.md) | 建库 → 选模型 → 传文件 → 看切片 |

### 工作区（workspace/）

| 文档 | 内容 |
|---|---|
| [会话问答](workspace/01-chat.md) | 对话、工具调用、引用、图文问答、长期记忆 |
| [知识门户](workspace/02-portal.md) | 普通成员的入口页：提问框、公共知识库、团队知识库 |
| [内容审批](workspace/03-review.md) | 文档 / FAQ / 删除 / 授权变更 / 答案复核 / 授权复核 |
| [FAQ 管理](workspace/04-faq.md) | 问答对的增删改查、批量导入导出、AI 生成相似问 |
| [消息中心与个人设置](workspace/05-notification-and-profile.md) | 通知、个人资料、修改密码 |
| [团队与成员](workspace/06-team.md) | 创建团队、邀请码、角色、审批设置、转让与退出 |
| [存储后端](workspace/07-storage-backend.md) | 团队独立对象存储配置与测试连接 |

### 知识库（knowledge/）

| 文档 | 内容 |
|---|---|
| [知识库列表与新建](knowledge/01-kb-list.md) | 文件夹、新建知识库、可见等级、删除 |
| [知识库配置](knowledge/02-kb-settings.md) | 模型与检索、元数据 Schema、标签集、关系增强、问答 Prompt、访问权限、导出 |
| [文档列表与文档操作](knowledge/03-documents.md) | 搜索结果、状态、行操作、版本历史、分享口令 |
| [文档导入](knowledge/04-import.md) | 文件 / URL 导入、预设模版、高级参数、质量告警 |
| [人工录入](knowledge/05-manual-input.md) | 纯文本 / Markdown、FAQ 问答对、手动录入文档 |
| [切片预览与版本](knowledge/06-chunks.md) | 查看切片、编辑、删除、历史与回滚 |
| [成员管理](knowledge/07-members.md) | 知识库内的管理员 / 成员 / 只读 |
| [检索测试](knowledge/08-search-test.md) | 四种检索模式、参数、结果反馈 |
| [知识图谱与关系增强](knowledge/09-graph.md) | 图谱可视化、图谱分析、声明式关系来源 |

### 配置与运营（operations/）

| 文档 | 内容 |
|---|---|
| [模型配置](operations/01-models.md) | 六类模型的注册、拉取、默认、测试连接 |
| [API Key 与接入应用](operations/02-keys-and-apps.md) | 团队凭证、能力范围、外部接入主体 |
| [数据源](operations/03-datasource.md) | 飞书 / Confluence / URL / API 推送、同步历史、身份映射 |
| [MCP 服务、Webhook 与 Prompt 模板](operations/04-mcp-webhook-prompt.md) | 工具挂载、事件回调、问答模板版本 |
| [额度与用量](operations/05-quota-usage.md) | 存储额度、扩容申请、试用模型用量 |
| [平台运营](operations/06-platform.md) | 平台概览、存储额度、试用模型池、检索分析、反馈、工单、任务中心、动态配置、联网搜索、审计、保留期、链路排障、重建索引 |
| [评测体系](operations/07-evaluation.md) | 数据集、评测任务、结果与基线、候选池、质量门禁、参数微调 |

### 附录

- [常见问题与权限速查](faq.md) —— 谁能看到什么、每个页面报错怎么处理

---

> 继续往深处走：能力边界与扩展方式见 [二开扩展体系](../extension-guide.md)，评测指标口径见 [RAG 评测指南](../evaluation-guide.md)，配置项含义见 [配置分层与操作指南](../configuration.md)。
