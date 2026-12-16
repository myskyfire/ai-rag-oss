# ai-rag-service-java 开发规范

## 必读文档（代码生成前必须参考）

| 文档 | 路径 | 说明 |
|------|------|------|
| 项目宪法 | `../ai-rag-web/.specify/memory/constitution.md` | 项目治理、工程原则、不可变准则 |
| Java Copilot 指令 | `.github/copilot-instructions.md` | Java 开发红线/强制/推荐规范（自包含模块、命名、OOP、集合、并发等） |

## 核心约束（来自 constitution.md + copilot-instructions.md）

### 模块分层
- **ai-rag-common**: 枚举(`domain/enums/`)、基础响应包装(`common/response/`)、异常(`common/exception/`)、常量(`common/constant/`)、Trace工具(`common/trace/`)
- **ai-rag-dao**: Entity、Mapper、Repository（只依赖 Entity，不依赖 Domain DTO/VO）
- **ai-rag-service**: DomainService、UseCase、DTO(`domain/*/dto/`)、VO(`domain/*/vo/`)
- **ai-rag-web**: Controller、Request、Filter、Application 启动入口、资源配置
- **ai-rag-framework**: 框架配置

### 分层禁止事项
- DAO 层（Repository）**禁止** import Domain 层（service）的 DTO
- Controller 层 Request → toCommand() → UseCase，不要跨层传参
- 各层只用本层的对象，转换在调用边界完成

### 禁止使用 `Map<String, Object>`
按 constitution.md 禁止性约束：必须定义明确的 DTO 或封装类型。
构建临时 JSON 对象时使用 `cn.hutool.json.JSONObject`（`JSONUtil.createObj()`）。

### copilot-instructions.md 红线条款摘要
- **命名**：类 UpperCamelCase，方法/参数 lowerCamelCase，常量全大写下划线
- **OOP**：POJO 用包装类型不用基本类型；构造器不放业务逻辑
- **注释**：【红线】所有接口、类、方法 MUST 写标准 Javadoc，禁止用 `//` 注释替代
- **集合**：判空用 `isEmpty()` 不用 `size()==0`；`toMap` 必须提供合并函数
- **并发**：禁止显式创建线程；ThreadLocal 必须 `remove()`；锁内禁止 RPC
- **日期**：年份小写 `yyyy`；禁止 `java.sql.Date/Time/Timestamp`
- **异常**：禁止吞异常；分类明确，封装为领域自定义异常
- **日志**：使用 slf4j `{}` 占位符；消息需脱敏

### 技术栈约束
- SpringBoot + SpringCloud + MyBatis-Plus
- MySQL、Redis、Elasticsearch
- 中间件：RabbitMQ、Apollo、Nginx
- 工具优先 Hutool

## 修改代码流程（强制执行）

任何代码改动前，必须按顺序读以下文档：

1. **设计文档** — `../ai-rag-doc/` 下相关文档（先设计后开发）
2. **项目宪法** — `../ai-rag-web/.specify/memory/constitution.md`（项目治理、工程原则、不可变准则）
3. **Java 开发规范** — `.github/copilot-instructions.md`（Java 红线/强制/推荐规范）

完成阅读后再确认改动范围 → 实现 → 编译验证。
