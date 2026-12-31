# 声明式关系导入指南（集成侧）

> 面向把 CMDB、代码调用链、PRD 追溯矩阵等**权威关系数据**接入知识中台的集成方。
> 终端用户不需要理解本指南：导入成功后，知识图谱页面会自动优先使用已核实关系，并标注「已核实关系」。

## 1. 定位与边界

| 维度 | 声明式关系（declared） | 自动抽取图（inferred） |
|---|---|---|
| 来源 | 调用方显式提交受控 manifest | 文档上传后 LLM 自动抽取 |
| 可信度 | 权威事实、可审计（同步历史、来源锚点） | 概率性结果，仅作参考线索 |
| 用途 | 精确影响分析、关系问答确定答案 | 发现未整理的关系、补充召回 |
| 用户侧标签 | 已核实关系 | 参考线索 |

两条链路分区存储，**不合并为一张事实图**；服务端自动选源优先级为「已同步成功的声明式关系」→「自动抽取图」，用户侧不再选择来源类型或填写命名空间。

## 2. manifest 格式

以 [examples/relationship-manifest-cmdb.json](../examples/relationship-manifest-cmdb.json) 为完整可运行示例。

| 字段 | 必填 | 说明 |
|---|---|---|
| `sourceNamespace` | 是 | 来源命名空间，≤64 字符，如 `cmdb-prod`；同一命名空间内按 `sourceRef` 幂等 |
| `sourceRef` | 是 | 来源引用标识，如 `cmdb-service-topology-2026-12` |
| `version` | 否 | manifest 版本，用于同步历史追溯 |
| `entities[]` | 是 | 受控字段：`externalId`、`externalType`、`name`、`status`、`version`、`sourceRef`、`contentHash` |
| `relations[]` | 是 | 受控字段：`fromExternalId`、`toExternalId`、`relation`、`impactDirection`、`sourceRef`、`evidenceRef`、`version` |

manifest 只接受白名单字段；不允许携带 Cypher、节点标签、正文内容或图库凭据。所有实体与关系都必须落在当前知识库范围内，未锚定记录不会作为已确认正文证据。

## 3. 导入流程（三步）

前置：调用方需具备目标知识库访问权限（服务账号 / API Key 均可）。

```bash
KB_ID=2131759330750529537
BASE=http://localhost:8080/ai-rag-service-java   # 含 context-path（2026-12-29 代码校准：Java 服务 context-path=/ai-rag-service-java）
MANIFEST=@examples/relationship-manifest-cmdb.json

# 1) 预校验：检查字段、来源范围与受控约束，不写库
curl -X POST "$BASE/rag/kbs/$KB_ID/relationship-sources/validate" \
  -H "Content-Type: application/json" \
  -d "$MANIFEST"

# 2) 试运行：返回将新增/更新的节点边数量与未锚定数，不写库
curl -X POST "$BASE/rag/kbs/$KB_ID/relationship-sources/sync?dryRun=true" \
  -H "Content-Type: application/json" \
  -d "$MANIFEST"

# 3) 正式同步：幂等写入；重复提交同一 sourceNamespace + sourceRef 会更新而非重复插入
curl -X POST "$BASE/rag/kbs/$KB_ID/relationship-sources/sync" \
  -H "Content-Type: application/json" \
  -d "$MANIFEST"
```

其他端点：

- `GET /rag/kbs/{kbId}/relationship-sources?sourceNamespace=&pageNo=&pageSize=`：查询来源登记与受控同步历史（只记录节点/边数量、按关系统计、未锚定数与截断原因，不记录正文或凭据）。
- `POST /rag/kbs/{kbId}/relationship-sources/{sourceId}/rerun?dryRun=false`：按已登记范围重放最近一次 manifest，调用方不能提交替代 manifest。

## 4. 导入后的用户使用路径

1. 知识库设置 →「关系增强」打开（若未导入声明式关系，自动抽取图同样生效）。
2. 进入知识库 →「知识图谱」快捷卡片，选择实体，点「查上下游依赖 / 影响范围 / 关联文档」。
3. 服务端自动判断：存在同步成功的声明式关系时使用「已核实关系」，否则回退「参考线索」；结果带可点回原文的正文证据。
4. 聊天问答中若命中关系，答案下方显示「关系依据」标签，可点回原文核对。

## 5. 运维与失败处理

- 同步失败（来源配置错误、Neo4j 超时、部分声明数据失败）**不回滚**主 RAG 条目、向量索引与文本检索状态；审计记录失败原因。
- 重新同步同一 `sourceNamespace` + `sourceRef` 即可修正数据；需要变更来源范围时更换 `sourceRef` 并保留旧来源的同步历史。
- 声明式关系与自动抽取图共用 `NEO4J_ENABLED` 部署开关；关闭关系增强时不再发起图谱读写，历史数据保留，重开即恢复。
