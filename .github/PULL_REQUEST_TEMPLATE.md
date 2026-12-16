## 改了什么

<!-- 一句话说明，并关联 Issue，如：Closes #123 -->

## 为什么这样改

<!-- 背景与取舍；若涉及新能力，请说明为何停在这一级扩展阶梯 -->

## 二开阶梯自检（CONTRIBUTING.md）

- [ ] 本次停在哪一级：**L1 配置 / L2 扩展点 / L3 侧载 / L4 改源码**
- [ ] 若非 L4，说明为何不能通过更轻的一级实现：
- [ ] 若新增配置项，"准入三件套"已齐：
  - [ ] `application*.properties` / `config.py` 用 `${VAR:默认值}` 或 `os.getenv`，默认值与现状一致
  - [ ] `.env.example` 已登记变量（用途 + 分组）
  - [ ] `ai-rag-doc/配置分层设计（.env唯一入口）.md` 已同步

## 文档与状态

- [ ] 设计类改动已在 `ai-rag-doc/` 新增或更新文档
- [ ] 已同步更新 `ai-rag-doc/RAG平台功能实现状态详细清单.md`
- [ ] 版本/能力描述有变化时，README 已同步（避免文档过时）

## 验证

```bash
# 按改动范围勾选执行过的命令
```

- [ ] Java：`cd ai-rag-service-java && mvn test`
- [ ] Python：`cd ai-rag-service-python && python -m pytest tests -q`
- [ ] 前端：`cd ai-rag-web && npm run build`
- [ ] SQL：新增迁移的幂等性已验证（可重复执行）
- [ ] Docker：如改 compose，相关 profile 已通过 `docker compose config --quiet`

## 其他

<!-- 破坏性变更 / 迁移注意事项 / 需要 Reviewer 特别关注的地方 -->
