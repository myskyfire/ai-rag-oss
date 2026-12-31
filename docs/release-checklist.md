# 发布检查单（Release Checklist）

> 目的：把「代码能跑」收敛成「可复现、可发布、可升级」的发布流程。每次打版本 tag 前逐项勾选。
> 配套脚本：`.github/workflows/ci.yml`（CI）、`ai-rag-service-java/scripts/eval-gate.sh`（远程评测门禁）、
> `scripts/perf_smoke.py`（性能冒烟）、`ai-rag-oss/tools/sync_to_oss.py`（开源镜像同步）。

## 1. 代码与版本

- [ ] 工作区干净：`git status --short` 无未提交改动（含 `*.log` 之外的临时产物目录）
- [ ] `CHANGELOG.md` 顶部已按版本记录本次条目（含新增/修复/边界说明）
- [ ] 版本号已同步：`README.md` 版本徽章 / 后端 `pom.xml`（`<version>`） / `ai-rag-web/package.json`
- [ ] 主线与开源镜像 `ai-rag-oss` 无漂移；发布后执行 `python ai-rag-oss/tools/sync_to_oss.py` 并推送镜像仓库

## 2. 自动化门禁（全部必过）

- [ ] CI 四个 job 全绿：Java Build & Test、Python Syntax + Unit Tests、Web Build（含 vitest）、SQL Migration Check
- [ ] Java 越权回归门禁：`bash ai-rag-service-java/scripts/security-regression-gate.sh` 全绿
- [ ] Python 纯逻辑单测：CI 的 pytest 子集（含 `test_eval_core_contract.py`、`test_replica_diff.py`）全绿
- [ ] Python 全量单测（本地）：`cd ai-rag-service-python && python -m pytest -q`，已知 `test_task_consumer_does_not_fail_on_immediate_post_claim_heartbeat_gap` 为环境敏感用例，若仍挂起需在 CI 中明确排除并记录
- [ ] 前端单测：`cd ai-rag-web && npm run test:unit`（已接入 CI web job）
- [ ] 评测回归：`ai-rag-doc/eval-kit/test_eval_core.py` 契约测试通过
- [ ] 远程评测门禁（可选）：配置仓库变量 `RAG_EVAL_BASE_URL` / `RAG_EVAL_TASK_ID` 后由 `eval-gate.sh` 判定；`--token` 需为平台管理员身份（评测接口为平台级能力）

## 3. 端到端与性能基线

- [ ] 全新环境 `docker compose up -d` 后跑 `python scripts/api_e2e_test.py`（全量对外接口矩阵）全绿
- [ ] 性能冒烟留档（存档到 `ai-rag-doc/eval-assets/` 或发布说明）：
      `python scripts/perf_smoke.py --base-url http://127.0.0.1:8080 --token "$TOKEN" --kb-id <kbId> --concurrency 8 --requests 200 --output perf-report.json`
- [ ] 性能报告与上一版本对比 P95 / QPS / 错误率无显著回退（阈值由发布人确认并记录在发布说明）

## 4. 可靠性与运维演练

- [ ] 备份恢复演练：用 `deploy/backup/backup.sh` + `deploy/backup/restore.sh` 在测试环境完成一次真实恢复（详见 `docs/deployment-and-operations.md`），并校验 MySQL 与 Qdrant/OpenSearch 三端一致性
- [ ] 一致性巡检开启：`ai-rag.consistency.reconcile-enabled=true`（默认开），确认日志出现 `Reconciliation check: scanning ...`
- [ ] 巡检游标轮转覆盖全量条目（重启后从头部开始属预期）
- [ ] 新增/变更的 migrations 在 SQL job 中验证幂等（重复执行无报错）

## 5. 发布与回滚

- [ ] 打 tag 并生成 Release（附 CHANGELOG 摘要与性能基线）
- [ ] 镜像构建/推送完成，镜像标签与 git tag 一致
- [ ] 回滚预案：保留上一版本镜像与数据库迁移回滚说明（只增列/不删列的迁移默认向前兼容）