# 对象存储可替换设计（S3 抽象）

> 背景：MinIO 开源仓库已归档，社区版不再获得安全更新。RustFS、SeaweedFS 等 S3 兼容后端成为活跃替代。
> 目标：平台不绑定任何具体对象存储服务端，换后端只改配置/启动命令，不改应用代码，也不改数据库里的 `object_key`。

## 1. 核心判断：换服务端，不换协议客户端

MinIO 的 Java / Python SDK 本质是 **S3 协议客户端**，不是 MinIO 私有协议客户端：

- RustFS 官方明确支持 `mc`（MinIO Client）直接操作，是 drop-in 替代；
- SeaweedFS 的 S3 gateway 走标准 SigV4，官方示例用 rclone / s3cmd 接入。

因此本次改造的抽象点是「**平台代码 → S3 协议**」，而不是「平台代码 → 某个 SDK」。
SDK 仍可继续使用，未来若替换 SDK，也只需新增一个端口实现，业务侧无感。

## 2. 三层抽象

| 层 | 改造前 | 改造后 |
|---|---|---|
| 代码（Java） | 3 个调用方直接注入 `MinioGateway` 具体类 | 依赖 `ObjectStorage` 端口；`S3ObjectStorage` 实现；旧类名保留为 `@Deprecated` 委托兼容层 |
| 代码（Python） | `main.py` 直接 `from minio import Minio` 做健康检查；`storage_type` 配置定义了却从未生效 | 统一走 `ObjectStorageClient`（`from_settings` 工厂 + `health_check` + `describe`）；`provider` 从 `OBJECT_STORAGE_TYPE` 读取 |
| 配置 | `rag.minio.*` / `MINIO_*` 专有命名 | 新增 `rag.storage.*` / `S3_*` 中性命名；旧变量保留兼容 |
| 部署 | 写死 `minio/minio` 服务 | 主 compose + 两个 override 切换服务端；服务名保持 `minio`，内部 endpoint 恒为 `http://minio:9000` |

### Java 端口契约

```java
public interface ObjectStorage {
    void putObject(String objectKey, byte[] bytes, String contentType);
    // 流式上传（大文件，避免整份文件进 JVM 堆）；默认回退到字节数组，S3 实现须覆盖
    default void putObject(String objectKey, InputStream stream, long size, String contentType) { }
    InputStream getObject(String objectKey);
    String presignedGetUrl(String objectKey, int expiresSeconds);
    // 幂等删除（对象不存在视为成功）；默认空实现，S3 实现须覆盖
    default void deleteObject(String objectKey) { }
    default boolean isEnabled() { return true; }
}
```

实现 `S3ObjectStorage` 保留了原有的重试、自动建 bucket、预签名 URL 语义；
新增 provider 标识用于日志区分。**禁用时直接抛异常，不静默降级**（与既有设计一致）。

### 换后端的扩展点

新增一个 `ObjectStorage` 实现，用 `@ConditionalOnProperty(name = "rag.storage.provider", havingValue = "xxx")`
控制 provider，调用方无需改动。当前 `S3ObjectStorage` 是唯一实现，覆盖全部 S3 兼容后端。

## 3. 三种后端的启动方式

```bash
# MinIO（默认，开箱即用）
docker compose up -d

# RustFS（S3 API 9000 / console 9001，官方 /health 健康端点）
docker compose -f docker-compose.yml -f docker-compose.s3-rustfs.yml up -d

# SeaweedFS（单容器 master 9333 + volume 9080 + S3 gateway 9000）
docker compose -f docker-compose.yml -f docker-compose.s3-seaweedfs.yml up -d

# 叠加进阶组件（Langfuse / SearXNG / Neo4j）
docker compose -f docker-compose.yml -f docker-compose.s3-rustfs.yml --profile full up -d
```

### 后端差异与处理

| 后端 | 端口 | 凭据来源 | bucket 初始化 | 健康检查 |
|---|---|---|---|---|
| MinIO | 9000 / 9001 | `MINIO_ROOT_USER/PASSWORD` | `mc mb` | `mc ready local` |
| RustFS | 9000 / 9001 | `RUSTFS_ACCESS_KEY/SECRET_KEY` | `mc mb`（官方确认兼容） | `curl /health` |
| SeaweedFS | 9000 / 9333 | `s3.json` 身份文件，由 entrypoint 从 env 动态生成 | `weed shell → s3.bucket.create` | `weed ping -master` |

SeaweedFS 没有 9001 控制台，override 用 `ports: !override` 改成暴露 master UI（9333）。

## 4. 配置参考

统一使用 `S3_*`（旧 `MINIO_*` 保留兼容；容器内两者都由 `S3_*` 注入，本地非 compose 场景 Spring 会回退到旧变量）：

```env
S3_PROVIDER=minio            # 仅作标识，用于日志/监控
S3_ENDPOINT=http://127.0.0.1:9000
S3_BUCKET=ai-rag
S3_ACCESS_KEY=minioadmin
S3_SECRET_KEY=minioadmin
S3_PORT=9000
S3_CONSOLE_PORT=9001
S3_FORCE_PATH_STYLE=true     # AWS S3 时改 false
SEAWEEDFS_MASTER_PORT=9333   # 仅 SeaweedFS override 使用
```

Java 内部映射：`rag.storage.{provider,endpoint,bucket,access-key,secret-key,enabled,max-retries}`。
Python 内部映射：`OBJECT_STORAGE_{TYPE,ENDPOINT,BUCKET,ACCESS_KEY,SECRET_KEY}`。
Langfuse v3 的 S3 event upload 配置也跟随 `S3_*`，无需单独改。

## 5. 切换前必须注意

1. **数据卷不通用**：MinIO / RustFS / SeaweedFS 磁盘格式不同。override 沿用了 `minio-data` 卷名，
   但切换后端时**不要复用旧数据卷**，应重新初始化并迁移对象数据（可用 `mc mirror` / `rclone` 做 S3 到 S3 复制）。
2. **bucket 必须预建**：三个后端都由 init 容器自动创建 `ai-rag` 与 `langfuse-events`；
   若接外部 S3（AWS 等），需自行建桶并确认权限。
3. **预签名 URL 指向**：URL host 来自 `S3_ENDPOINT`。若前端与 S3 不在同一网络，需要让浏览器能访问该 endpoint
   （可配反向代理或对外域名）；后端切换后原有 `object_key` 无需变更。
4. **path-style**：三种后端都用 path-style；切 AWS S3 时把 `S3_FORCE_PATH_STYLE=false`，
   同时 Langfuse 的 `LANGFUSE_S3_EVENT_UPLOAD_FORCE_PATH_STYLE` 也会跟随。

## 6. 验证结论

- Java：`mvn -pl ai-rag-service,ai-rag-web -am compile` 通过；
  对象存储抽象 + 相关调用方共 22 例单测通过（含新增 `ObjectStorageAbstractionTest`）。
- Python：`test_object_storage_abstraction.py` + `test_storage_clients.py` 共 23 例通过。
- Compose：default / full / rustfs / rustfs+full / seaweedfs / seaweedfs+full 六种组合 `config --quiet` 全部通过；
  环境变量注入、镜像与 command、volume 挂载、bucket 初始化命令、端口覆盖均已渲染核对。

> 本轮未实际 `up -d` 拉取镜像（避免长时间下载）；首次切换后端时建议先 `docker compose ... config` 目视确认，再启动。
