# RAG 平台 SLO Runbook

> 配套：`servicemonitor-rag.yaml`（采集）、`prometheus-rules-rag.yaml`（告警）、`grafana-rag-overview.json`（看板）

## SLO 定义

| 指标 | 目标 | 错误预算（30 天） | 数据来源 |
|------|------|------------------|---------|
| 可用性（Java 控制平面） | 99.9% | 43m 停机 | `up{job="rag-java"}` |
| 可用性（Python 处理平面） | 99.5% | 3.6h 停机 | `probe_success{job="blackbox-rag-python"}` |
| 检索延迟 | P95 < 2s | — | `http_server_requests_seconds{uri="/rag/search"}` |
| 问答延迟 | P95 < 15s | — | `http_server_requests_seconds{uri="/rag/ask"}` |
| 5xx 错误率 | < 1%（5m 窗口） | — | `http_server_requests_seconds_count{status=~"5.."}` |

## 告警处置

### RagJavaDown
1. `kubectl get pods -l app=rag-java` 查看容器状态（CrashLoopBackOff → 看日志尾部）
2. `kubectl logs <pod> --tail=200`：常见原因——MySQL/Redis 连不上（启动即退出）、Apollo 配置中心不可达
3. 依赖挂了先修依赖，Java 会自动重连；进程 OOMKilled → 调大内存限制

### RagPythonDown
1. `curl http://<python-host>/health` 复核；看 `docker logs` / `kubectl logs`
2. Python 侧无外部强依赖（MySQL 挂了自动降级内存模式），DOWN 通常是进程崩溃或端口占用
3. Java 侧对 Python 的调用有降级（检索失败返回空结果），确认 Java 未连锁告警

### RagJavaErrorBudgetBurn（5xx > 2%）
1. Grafana 看板按 uri 维度定位是哪个接口在 5xx
2. 常见来源：`/rag/ask` LLM 超时（模型服务限流）、MySQL 连接池耗尽（`jvm_threads_states_blocked` 同步升高可佐证）
3. LLM 供应商问题：模型管理页切换默认模型（`kb_model` isDefault）验证恢复

### RagSearchLatencyHigh（检索 P95 > 2s）
1. 检查 rerank 是否开启（外部 rerank 服务延迟是 P95 主要来源），必要时临时关闭 rerank
2. Qdrant/OpenSearch 慢查询：看 Python 侧日志 `【检索】` 关键字的耗时分布
3. 确认没有大重建任务在跑（索引版本切换期间延迟会抖动）

### RagAskLatencyHigh（问答 P95 > 15s）
1. 大概率是 LLM 生成慢（15s SLO 里检索只占 2s 预算）
2. 看 AskUseCase 日志 `【LLM问答】生成完成 | answerLength=` 的时间差；answerLength 异常大 → 模型没守住 maxTokens
3. 多租户共用模型服务被限流时，考虑模型管理页配置备用模型

### RagJvmMemoryHigh（堆 > 90%）
1. 看 GC 面板：GC 频繁但堆降不下去 → 内存泄漏或缓存无界（重点排查 `PermissionCheckService` ACL 缓存、SseEmitter 未 complete 的积压）
2. 应急：滚动重启；根治：heap dump（`jmap -dump`）分析

### RagDependencyUnhealthy
1. `/actuator/health/readiness` 返回体里 `db` / `redis` 组件定位具体依赖
2. Redis 挂了：限流自动 fail-open、任务状态走 MySQL，功能降级可用——不阻塞但需尽快恢复

## 值班升级路径

- P0（双平面 DOWN / 数据丢失风险）：立即电话值班 + 平台负责人
- P1（单平面 DOWN / 错误预算烧尽）：值班工程师 30 分钟内响应
- P2（延迟/内存告警）：工作时间处理，当日闭环

## 已知缺口（后续补齐）

- [ ] Python 侧接入 `prometheus_client` 暴露 `/metrics`（任务队列深度、worker 处理速率），替换 blackbox 探活
- [ ] `RedisRateLimiter` / `ClamAvVirusScanner` 补 Micrometer Counter（`rag_ratelimit_rejected_total`、`rag_virus_detected_total`）
- [ ] LLM token/成本出图：`log_query` 表已有字段（V1.24.0），可先用 Grafana MySQL 数据源直连出图，或落 Counter 进 Prometheus
