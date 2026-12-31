---
status: active
owner: ai-rag-maintainers
last-verified: 2026-12-30
visibility: public
doc-class: C
---
# 贡献指南

感谢你对 AI-RAG 的关注！以下是参与贡献的约定。

## 分支与提交

- 主分支 `main` 保持可运行，所有改动通过 PR 合入
- 分支按用途命名，从 `main` 切出，合入后立即删除：`feat/…`、`fix/…`、`docs/…`、`chore/…`
- 一个 PR 只做一件事，合并方式为 Squash，保持 `main` 每条提交对应一个完整改动
- `main` 已开启保护：禁止强推与删除；依赖更新由 Dependabot 每月按生态聚合成单个 PR，不自动合并
- 提交信息使用中文或英文均可，建议格式：`<类型>: <简述>`
  - `feat:` 新功能
  - `fix:` 缺陷修复
  - `docs:` 文档
  - `refactor:` 重构
  - `test:` 测试
  - `chore:` 构建/依赖/杂项

## 代码规范

> 内部开发约束文档（原 `AGENTS.md`）已转入私有文档库，不随开源仓库发布；以下是公开摘要。

### Java (`ai-rag-service-java`)

- JDK 21，Spring Boot 4.2，Spring AI 2.1
- 分层：`web → service → dao → common`，禁止反向依赖
- DAO 层禁止 import service 层 DTO
- Controller 的 Request 对象通过 `toCommand()` 转 UseCase 入参，不跨层传参
- 禁止裸用 `Map<String, Object>`，临时 JSON 用 `JSONUtil.createObj()`
- 命名：类 `UpperCamelCase`，方法与参数 `lowerCamelCase`，常量全大写下划线

### Python (`ai-rag-service-python`)

- Python 3.11+，FastAPI
- 类型注解必备
- 对外行为改动需同步更新 `docs/` 下对应文档；内部设计记录按文末「文档治理」规则处理
- 测试在 `tests/`，`conftest.py` 已隔离外部中间件并强制占位模型；新增逻辑请补纯单测，`python -m pytest tests -q` 无需真实中间件

### 前端 (`ai-rag-web`)

- Vue 3 组合式 API（`<script setup>`）
- 组件放在 `src/components/`，页面放在 `src/views/`
- 不使用内联样式，样式写在 `<style scoped>`

## 二开扩展阶梯（从轻到重）

本项目坚持"能改配置就不写代码，能加实现就不改主线"的原则。新增能力时，**必须按下面顺序选择最轻的一级**，并在 PR 中说明为何停在这一级：

| 级别 | 做法 | 适用 | 是否改主线 |
|---|---|---|---|
| **L1 改配置** | `.env` 或 Web 界面/DB | 开关、阈值、连接地址、模型选择、KB 参数、权限 | 否 |
| **L2 实现扩展点** | 实现已有端口/SPI，或放入扩展目录 | 新搜索引擎、新文档解析器、新存储后端 | 否 |
| **L3 侧载** | 外部服务经标准协议（HTTP/MCP/Webhook）接入 | 自定义 AI 能力、外部工具、事件订阅 | 否 |
| **L4 改源码** | fork 并修改核心 | 仅算法/核心模型创新 | 是，最后手段 |

**配置准入规矩（L1）**：任何新增开关、阈值、第三方端点，必须同时满足三件套，缺一不得合入：
1. 在 `application*.properties` / `config.py` 中用 `${VAR:默认值}` 或 `os.getenv` 定义，**默认值与现状行为一致**；
2. 在 `.env.example` 中登记该变量并写清用途与分组；
3. 在 `docs/configuration.md`（配置项唯一真值）中同步说明。

**L2 扩展示例**：
- Java 扩展点：`com.airag.extension.ExtensionPoint` + `ExtensionRegistry`。实现接口后，工程内加 `@Component`，或打成 jar 在 `META-INF/services/` 声明（零改主线）。详见 `docs/extension-guide.md`。
- Python 解析器：把 `BaseParser` 子类放入 `extensions/parsers/`（或环境变量 `RAG_PARSER_EXTENSIONS_DIR` 指定目录），用类属性 `SUPPORTED_MODES` 声明支持的模式，启动自动发现。

## 提交前自检

```bash
# Java
cd ai-rag-service-java && mvn clean compile -DskipTests

# Python（conftest 已隔离中间件，无需真实依赖）
cd ai-rag-service-python && python -m pytest tests -q

# 前端
cd ai-rag-web && npm run build
```

## 文档治理

文档分四类，唯一入口：私有 `ai-rag-doc/RAG开发文档总索引与阅读顺序.md`；公开入口：`docs/README.md`。

| 类别 | 是什么 | 是否随代码改 | 位置 |
|---|---|---|---|
| A 契约 | 接口/字段错误码/配置/DDL/部署运维/安全边界，单一真值 | **契约变化时必须改** | `docs/http-api.md`、`docs/mcp-api.md`、`docs/api-fields-and-errors.md`、`docs/configuration.md`、`docs/deployment-and-operations.md`、`ai-rag-doc/RAG内部接口协议（Java↔Python）.md`、`ai-rag-doc/RAG数据库DDL与初始化设计文档.md`、`ai-rag-doc/RAG安全防护设计文档.md` |
| B 设计快照 | 历史设计方案/评估，冻结只读 | 不再回填；新决策写 ≤1 页 `ADR-<主题>.md` | `ai-rag-doc/`（front matter `status: frozen`） |
| C 记录 | CHANGELOG、能力总表、开关决策表、评测报告 | 每轮更新 CHANGELOG；报告只读不改旧报告 | `CHANGELOG.md`、`ai-rag-doc/RAG平台能力总表.md` 等 |
| D 归档 | 已被取代/过期/一次性文档 | 只读 | `ai-rag-doc/archive/` |

规则：
1. **默认不新建文档**：能写进 A 类真值、ADR 或 CHANGELOG 的不另起文件；每轮迭代文档改动 ≤3 个文件。
2. 所有受治理文档须带 front matter：`status / owner / last-verified / visibility / doc-class`（`scripts/doc-guard.py` 校验）。
3. 改接口/配置/DDL 后运行 `python scripts/doc-guard.py`（CI `docs` job 也会跑）：A 类文档中的接口路径、配置键、错误码、表名在代码中不存在即阻断。
4. **开源边界**：开源镜像 `ai-rag-oss` 只同步 `docs/`、根目录文件、服务 README、`examples`、`.github`；`ai-rag-doc/` 永不开源。内部内容不要放进 `docs/`。
5. `ai-rag-doc/archive/` 只读；发现被改动 `doc-guard` 会提示。

## 敏感信息

**绝对不要提交任何真实密钥、密码、内部域名。** 所有配置项一律通过环境变量注入，
默认值保持为空或占位符。提交前请自查：

```bash
grep -rn "password\s*=\s*[^$]" --include="*.properties" --include="*.yml" .
```

## 许可证

提交即表示你同意以 [Apache License 2.0](LICENSE) 授权你的贡献。
