# 跨系统身份传递 - 集成快速指南

> 阶段1实现：同账户体系支持  
> 文档日期：2026-07-02  
> 相关设计文档：[跨系统身份传递与权限隔离设计方案.md](./ai-rag-doc/跨系统身份传递与权限隔离设计方案.md)

> **2026-12-29 现状校准（覆盖下文历史示例）**：跨系统 Bearer 凭证当前只接受两类——① `sk-rag-` 前缀团队级 API Key（查 `kb_api_key` 实时校验 active/未过期，能力/KB 白名单/teamId/userId 读 DB）；② HS256 JWT 服务 Token（验签 + systemId 白名单，声明 systemId/externalUserId/internalUserId）。旧三段式简单 Token（`systemId:externalUserId:internalUserId`，如 `system-b:user123:456`）的兼容代码、`legacy-simple-token-enabled` 配置项、`SsoSyncFilter` 旧跨系统分支已**彻底移除**；下文 Phase 1 记录中的简单串示例仅为历史原貌，不再是可用方案。

---

## 快速了解

**核心功能：**
- ✅ 内部用户可通过Session调用（Sa-Token）
- ✅ 第三方系统可通过 Bearer 凭证调用（`sk-rag-` API Key / HS256 JWT）
- ✅ 系统准入：JWT 走 `CrossSystemProperties`/DB 白名单；API Key 以 `kb_api_key` 表记录为准
- ✅ 所有调用都通过统一的权限检查（基于internalUserId）
- ✅ 完整的审计日志记录调用方身份

**6层隔离架构：**
```
请求入口 → 系统准入 → Token解析 → 身份映射 → 权限检查 → SQL过滤
  ↓         ↓         ↓         ↓         ↓       ↓
拦截器   白名单     Bearer or  内部ID    ACL+    where userId=xxx
         校验       Session    映射      Scope    AND visibility
```

---

## 文件结构

```
ai-rag-service-java/
├── ai-rag-service/
│   └── src/main/java/com/airag/domain/
│       ├── identity/
│       │   ├── model/
│       │   │   └── UnifiedIdentity.java          ← 统一身份模型
│       │   └── service/
│       │       ├── UnifiedIdentityProvider.java  ← 身份提供器
│       │       └── [PermissionCheckService modified]
│       └── permission/
│           └── service/
│               └── [PermissionCheckService modified]
├── ai-rag-framework/
│   └── src/main/java/com/airag/framework/
│       ├── auth/
│       │   ├── config/
│       │   │   └── CrossSystemProperties.java       ← 系统准入白名单配置
│       │   └── interceptor/
│       │       └── CrossSystemAuthInterceptor.java ← 拦截器（准入+解析）
│       └── config/
│           └── WebMvcConfig.java                   ← 拦截器注册
└── ai-rag-web/
    └── src/main/java/com/airag/controller/
        └── [SearchController modified]
```

---

## 使用场景

### 场景1：内部用户通过Web前端调用

**请求流程：**
```
1. 用户在浏览器登录 → Sa-Token Session建立
2. 前端发起检索请求 → Request自动携带Session
3. CrossSystemAuthInterceptor拦截 → 没有Bearer Token，跳过
4. PermissionCheckService → 从UnifiedIdentityProvider获取身份
   → UnifiedIdentityProvider从Session读取用户信息
   → 返回UnifiedIdentity（isInternalUser=true）
5. 权限检查通过 → 执行查询
```

**Curl示例：**
```bash
# 浏览器自动发送Cookie。端口口径：容器内 Java 8080 / Python 8000；本地裸跑 Java 与 Python 均为 80。
curl -X POST http://localhost:8080/api/rag/search \
  -H "Content-Type: application/json" \
  -d '{"knowledgeBaseId": 123, "query": "test"}'
```

**日志输出：**
```
检索请求 [caller=InternalUser[1], kb=123, isCrossSystem=false]
```

---

### 场景2：第三方系统调用

**需求说明：**
- 第三方系统通过团队级 API Key 或 HS256 JWT 接入
- API Key 绑定 RAG 平台 userId/teamId；JWT 声明 externalUserId 并映射到 internalUserId
- 系统调用 RAG 搜索接口

**请求流程：**
```
1. system-b 准备凭证（二选一）：
   ① sk-rag- 团队级 API Key（权限实时读 kb_api_key 表）
   ② HS256 JWT，claim 含 systemId=system-b, externalUserId=user123, internalUserId=456
2. system-b 发起 HTTPS 请求 + Authorization header
3. CrossSystemAuthInterceptor 拦截 → 解析 Bearer 凭证
   → API Key：查库校验 active/未过期，回写 last_used_at；JWT：验签 + systemId 白名单校验
   → 创建UnifiedIdentity：
     - externalUserId="user123"（JWT claim；API Key 取绑定用户）
     - externalSystemId="system-b"
     - internalUserId=456
     - isCrossSystem=true
   → 注入到RequestContext
4. PermissionCheckService → 从UnifiedIdentityProvider获取身份
   → 使用internalUserId=456进行权限检查
5. 权限检查通过 → 执行查询
```

**Curl示例：**
```bash
# API Key
curl -X POST https://rag.example.com/api/rag/search \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-rag-xxxxxxxx" \
  -H "X-Trace-Id: trace-xyz" \
  -d '{"knowledgeBaseId": 123, "query": "test"}'

# 或 HS256 JWT
curl -X POST https://rag.example.com/api/rag/search \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer <HS256 JWT>" \
  -H "X-Trace-Id: trace-xyz" \
  -d '{"knowledgeBaseId": 123, "query": "test"}'
```

**日志输出：**
```
跨系统调用 [traceId=trace-xyz, method=POST, path=/api/rag/search, 
           caller=system-b:User[user123->456], source=system-b]
检索请求 [caller=system-b:User[user123->456], kb=123, isCrossSystem=true]
```

---

## 代码集成示例

### 1. 在Service中获取当前用户身份

```java
@Service
public class MyService {
    
    @Autowired
    private UnifiedIdentityProvider identityProvider;
    
    public void doSomething() {
        // 获取当前身份
        UnifiedIdentity identity = identityProvider.getCurrentIdentity();
        
        // 检查是否为管理员
        if (identity.isAdmin()) {
            // 管理员逻辑
        }
        
        // 检查是否为跨系统调用
        if (identity.isCrossSystem()) {
            // 记录审计日志
            LOGGER.info("来自{}的跨系统调用", identity.getExternalSystemId());
        }
        
        // 获取用户ID（内部ID）
        Long userId = identity.getInternalUserId();
    }
}
```

### 2. 在权限检查中使用

```java
@Service
public class PermissionCheckService {
    
    // 权限检查会自动使用UnifiedIdentity中的internalUserId
    // 不需要改动现有的canAccess()逻辑
    
    public void requireAccess(String resourceType, Long resourceId, 
                             String visibilityScope, Long resourceTeamId, 
                             Long resourceOwnerId) {
        // getCurrentUserId()内部已集成UnifiedIdentityProvider
        // 自动支持内部用户和跨系统用户
        boolean hasAccess = canAccess(resourceType, resourceId, visibilityScope, 
                                      resourceTeamId, resourceOwnerId);
        
        if (!hasAccess) {
            throw new BizException(ErrorCodes.PERMISSION_DENIED);
        }
    }
}
```

### 3. 在Controller中记录审计信息

```java
@RestController
@RequestMapping("/api/rag/xxx")
public class MyController {
    
    @Autowired
    private UnifiedIdentityProvider identityProvider;
    
    @PostMapping
    public ApiResponse<Object> myEndpoint(@Valid @RequestBody MyRequest request) {
        // 获取身份并记录
        UnifiedIdentity identity = identityProvider.getCurrentIdentity();
        if (identity != null) {
            LOGGER.info("API调用 [caller={}, action=myEndpoint, resource={}]",
                       identity.getCallerIdentifier(),
                       request.getResourceId());
        }
        
        // ... 执行业务逻辑
        return ApiResponse.success(result);
    }
}
```

---

## Bearer 凭证格式（现状）

跨系统仅接受两类标准凭证，旧三段式简单 Token 已彻底移除。

### ① 团队级 API Key

```
Authorization: Bearer sk-rag-xxxxxxxx
```

| 项 | 说明 |
|------|------|
| 前缀 | `sk-rag-` |
| 存储 | `kb_api_key` 表仅存 SHA-256 哈希，明文只在创建时回传一次 |
| 校验 | 每次调用实时查库：status=active、未过期、已绑定用户；回写 `last_used_at` |
| 权限 | capabilities + KB 白名单 + teamId/userId 实时生效，吊销/过期立即切断 |

### ② HS256 JWT 服务 Token

```
Authorization: Bearer <HS256 JWT>
```

| Claim | 含义 | 来源 |
|------|------|------|
| `systemId` | 调用方系统标识，须命中白名单 | 签发方 |
| `externalUserId` | 调用方系统的用户ID | 签发方 |
| `internalUserId` | RAG 平台的内部用户ID | 签发方/映射 |
| `keyId`（可选） | 绑定的 API Key ID，吊销即切断 | 签发服务端写入 |

验签密钥取 `rag.cross-system.systems[n].jwt-secret` 或全局 `rag.cross-system.jwt-secret`，并校验 exp/nbf/iat。

---

## 系统准入配置

JWT 链路接入时，RAG 平台侧需先在配置/DB 中注册其 `systemId` 白名单，否则请求会被拦截器拒绝；API Key 链路以 `kb_api_key` 表记录为准（页面可维护），不读此项。

### 配置方式

**application.properties**（基础配置）：

```properties
# ═══════════════════════════════════════════════════════════════
# 跨系统调用准入配置（不同账户体系的第三方系统白名单）
# systemId 需与 Token 中传递的第一段完全一致
# 后续如有需要可改为数据库表维护
# ═══════════════════════════════════════════════════════════════
rag.cross-system.systems[0].system-id=aiops
rag.cross-system.systems[0].system-name=智能运维平台

rag.cross-system.systems[1].system-id=system-b
rag.cross-system.systems[1].system-name=B系统
```

**校验流程**：

```
请求到达 → CrossSystemAuthInterceptor
         → 解析 Token 得到 systemId
         → CrossSystemProperties.isAllowed(systemId)
         → 不在白名单 → 拒绝，日志: "未授权的系统调用：systemId=xxx"
         → 在白名单 → 继续解析身份信息
```

**未准入时的日志**：

```
WARN  CrossSystemAuthInterceptor - 未授权的系统调用：systemId=unknown-system
```

### 实现类

`CrossSystemProperties` 位于 `ai-rag-framework/.../auth/config/`，通过 `@ConfigurationProperties(prefix = "rag.cross-system")` 绑定配置，提供 `isAllowed(systemId)` 方法供拦截器调用。

---

## 阶段2-4规划（未实现）

### 阶段2：不同账户体系支持（部分已落地）

**已落地：**
- JWT 签名/时效/白名单校验；API Key 哈希存储、过期与吊销
- JWT `kb:<id>` scope 与 API Key capabilities/KB 白名单收窄

**仍未落地：**
- AccountMapping 表记录外部→内部用户映射（当前 JWT 由签发方直接给 internalUserId）

### 阶段3：权限细化管理

- OAuth Scope管理
- 单个Token的权限限制
- Token失效时间管理

### 阶段4：实时同步机制

- Webhook支持外部系统权限变更同步
- 权限缓存和失效策略
- 分布式权限缓存

---

## 安全建议

### 当前（阶段1）

| 建议 | 优先级 | 说明 |
|------|--------|------|
| 使用HTTPS | ⚠️ 高 | Bearer Token必须加密传输 |
| Token日志 | ⚠️ 高 | 不要在日志中打印完整Token |
| 速率限制 | ⚠️ 中 | 限制跨系统调用频率 |
| 审计日志 | ⚠️ 中 | 记录所有跨系统调用 |

### 迁移计划

```
阶段1 (当前)      阶段2 (6个月)      阶段3 (12个月)
├─ Bearer Token  ├─ JWT Token      ├─ OAuth2
├─ HTTPS         ├─ Token签名      ├─ Token Scope
├─ 简单映射      ├─ AccountMapping ├─ Webhook同步
└─ 审计日志      └─ Token过期      └─ 权限缓存
```

---

## 调试技巧

### 1. 验证拦截器是否被调用

在CrossSystemAuthInterceptor中添加调试日志：
```java
@Override
public boolean preHandle(HttpServletRequest request, HttpServletResponse response,
                        Object handler) throws Exception {
    String authHeader = request.getHeader(AUTHORIZATION_HEADER);
    LOGGER.debug("拦截器处理请求：method={}, path={}, hasAuth={}",
                request.getMethod(),
                request.getRequestURI(),
                authHeader != null);
    // ...
}
```

### 2. 验证身份是否被正确设置

在Controller中检查：
```java
UnifiedIdentity identity = identityProvider.getCurrentIdentity();
LOGGER.info("当前身份：{}", identity);
```

### 3. 权限检查日志

在PermissionCheckService中添加详细日志：
```java
LOGGER.info("权限检查 [userId={}, resource={}:{}, scope={}, canAccess={}]",
           currentUserId, resourceType, resourceId, visibilityScope, result);
```

---

## 测试用例

### 内部用户测试

```java
@Test
public void testInternalUserSearch() {
    // 设置Session中的用户信息
    loginAsUser(userId=1, teamId=1);
    
    // 执行API调用
    SearchRequest request = new SearchRequest();
    request.setKnowledgeBaseId(123);
    ApiResponse response = searchController.search(request);
    
    // 验证：
    // - 返回200 OK
    // - 日志中显示：caller=InternalUser[1], isCrossSystem=false
    // - 查询结果仅包含用户1可见的文档
}
```

### 跨系统调用测试

```java
@Test
public void testCrossSystemSearch() {
    // 构造 Bearer 凭证（二选一：API Key 或 HS256 JWT）
    String header = "Bearer sk-rag-xxxxxxxx";
    // 或: String header = "Bearer <HS256 JWT>";

    // 执行API调用
    SearchRequest request = new SearchRequest();
    request.setKnowledgeBaseId(123);

    ApiResponse response = searchControllerWithHeader(request, header);

    // 验证：
    // - 返回200 OK
    // - 日志中显示：caller=system-b:User[user123->456], isCrossSystem=true
    // - 查询结果仅包含用户456可见的文档
}
```

---

## 常见问题

### Q1: 如何获取跨系统凭证？

**A:** 两类凭证二选一：
- **API Key**：在平台「应用/API Key」管理页创建 `sk-rag-` 前缀 Key，绑定用户、团队、能力与 KB 白名单，明文只回传一次；
- **JWT**：由受信服务端用 `ServiceTokenExchangeService` 签发 HS256 JWT，claim 含 `systemId/externalUserId/internalUserId`（可带 `keyId`、`kb:<id>` scopes）。

旧三段式简单 Token（`{systemId}:{externalUserId}:{internalUserId}`）已移除，不要再生成。

### Q2: 跨系统用户能否创建知识库？

**A:** 能，取决于权限设置。如果绑定/映射到 RAG 平台用户 456 有创建权限，那么调用者也可以创建。

### Q3: 第三方凭证过期后怎么办？

**A:** API Key 设置 `expires_at`，过期或在页面吊销后立即切断（实时查库）；JWT 靠 exp 声明过期，绑定 `keyId` 时吊销对应 Key 即切断该系统全部 token。

### Q4: 如何追踪跨系统调用？

**A:** 使用X-Trace-Id header和externalSystemId：
```
日志搜索: caller="system-b:User*" AND source="system-b"
```

---

## 下一步

1. **运行单元测试**验证逻辑正确性
2. **本地集成测试**验证完整流程
3. **编写测试场景**覆盖内部和跨系统调用
4. **文档更新**添加API文档
5. **安全审查**验证没有权限提升漏洞

---

## 参考文档

- [跨系统身份传递与权限隔离设计方案.md](./ai-rag-doc/跨系统身份传递与权限隔离设计方案.md) - 完整设计文档
- [RAG接口设计文档（HTTP-MCP）.md](./ai-rag-doc/RAG接口设计文档（HTTP-MCP）.md) - API规范
- [RAG权限模型详细设计文档.md](./ai-rag-doc/RAG权限模型详细设计文档.md) - 权限规范

