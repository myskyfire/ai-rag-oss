# 贡献指南

感谢你对 AI-RAG 的关注！以下是参与贡献的约定。

## 分支与提交

- 主分支 `main` 保持可运行，所有改动通过 PR 合入
- 提交信息使用中文或英文均可，建议格式：`<类型>: <简述>`
  - `feat:` 新功能
  - `fix:` 缺陷修复
  - `docs:` 文档
  - `refactor:` 重构
  - `test:` 测试
  - `chore:` 构建/依赖/杂项

## 代码规范

后端两个仓库根目录有 `AGENTS.md`，描述该仓库的分层约束与编码红线，**提交前请先阅读对应仓库的 `AGENTS.md`**：

- [ai-rag-service-java/AGENTS.md](ai-rag-service-java/AGENTS.md)
- [ai-rag-service-python/AGENTS.md](ai-rag-service-python/AGENTS.md)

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
- 文档处理流程改动需同步更新 `ai-rag-doc/` 下对应说明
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
3. 在 `ai-rag-doc/配置分层设计（.env唯一入口）.md` 中同步说明。

**L2 扩展示例**：
- Java 扩展点：`com.airag.extension.ExtensionPoint` + `ExtensionRegistry`。实现接口后，工程内加 `@Component`，或打成 jar 在 `META-INF/services/` 声明（零改主线）。详见 `ai-rag-doc/二开扩展体系设计.md`。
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

## 文档

设计类改动请在 `ai-rag-doc` 下同步更新或新增文档，并在
`RAG开发文档总索引与阅读顺序.md` 中登记。

## 敏感信息

**绝对不要提交任何真实密钥、密码、内部域名。** 所有配置项一律通过环境变量注入，
默认值保持为空或占位符。提交前请自查：

```bash
grep -rn "password\s*=\s*[^$]" --include="*.properties" --include="*.yml" .
```

## 许可证

提交即表示你同意以 [Apache License 2.0](LICENSE) 授权你的贡献。
