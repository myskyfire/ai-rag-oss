"""
存储客户端（S3 兼容对象存储 + OpenSearch/ES + Qdrant）。

对象存储层只依赖 S3 协议，不绑定具体服务端：
MinIO / RustFS / SeaweedFS / AWS S3 均可通过 OBJECT_STORAGE_* 配置切换。
minio Python SDK 在此仅作为 S3 协议客户端使用。

设计依据：
- RAG索引与检索底座配置设计文档.md — ES/Qdrant 索引映射与配置
- RAG索引双写一致性与可靠性设计文档.md §12 — 存储层可靠性要求
- RAG部署架构与网络拓扑设计文档.md — 各存储组件连接配置
"""

import asyncio
import logging
import os
import tempfile
import uuid
from pathlib import Path
from datetime import timedelta
from io import BytesIO
from urllib.parse import urlparse

from minio import Minio
from minio.error import S3Error
from elasticsearch import Elasticsearch
from elasticsearch.helpers import bulk
from qdrant_client import QdrantClient as RawQdrantClient
from qdrant_client.http import models as qdrant_models

logger = logging.getLogger(__name__)


class StorageUnavailableError(RuntimeError):
    """存储副本（Qdrant/OpenSearch）被禁用或不可达，且未开启内存降级时的受控异常。"""



class ObjectStorageClient:
    def __init__(
        self,
        endpoint: str = "http://localhost:9000",
        access_key: str = "minioadmin",
        secret_key: str = "minioadmin",
        bucket: str = "ai-rag",
        secure: bool = False,
        enabled: bool = False,
        provider: str | None = None,
    ) -> None:
        # provider 只用于标识后端/日志；客户端统一走 S3 协议，服务端可替换。
        # 从 env 读取可让已有的 OBJECT_STORAGE_TYPE 配置零侵入生效。
        self.provider = provider or os.getenv("OBJECT_STORAGE_TYPE", "minio")
        self.endpoint = endpoint
        self.bucket = bucket
        self.access_key = access_key
        self.secret_key = secret_key
        self.secure = secure
        self.enabled = enabled
        self._client: Minio | None = None
        self._memory_mode = not enabled
        self._memory_objects: dict[str, str] = {}

    def _build_client(self) -> Minio:
        parsed = urlparse(self.endpoint)
        endpoint = parsed.netloc or parsed.path
        return Minio(
            endpoint,
            access_key=self.access_key,
            secret_key=self.secret_key,
            secure=self.secure,
        )

    def describe(self) -> dict[str, object]:
        """供健康检查/日志使用的后端描述（不含密钥）。"""
        return {
            "provider": self.provider,
            "endpoint": self.endpoint,
            "bucket": self.bucket,
            "enabled": self.enabled,
        }

    async def health_check(self) -> bool:
        """真实探测 S3 后端可用性（不触发内存降级）。"""
        client = self._build_client()
        return bool(await asyncio.to_thread(client.bucket_exists, self.bucket))

    @classmethod
    def from_settings(cls, settings) -> "ObjectStorageClient":
        """从配置对象构造客户端；调用方只需一行，无需感知具体后端。"""
        cfg = settings.object_storage
        return cls(
            endpoint=cfg.endpoint,
            bucket=cfg.bucket,
            access_key=cfg.access_key,
            secret_key=cfg.secret_key,
            secure=cfg.secure,
            enabled=cfg.enabled,
            provider=cfg.storage_type,
        )

    async def _ensure_client(self) -> Minio | None:
        if self._memory_mode:
            return None
        if self._client is None:
            try:
                client = self._build_client()
                exists = await asyncio.to_thread(client.bucket_exists, self.bucket)
                if not exists:
                    await asyncio.to_thread(client.make_bucket, self.bucket)
                self._client = client
                logger.info("【对象存储】客户端初始化 | provider=%s | endpoint=%s | bucket=%s",
                            self.provider, self.endpoint, self.bucket)
            except Exception:
                self._memory_mode = True
                logger.exception(
                    "【对象存储】连接失败，降级为内存模式 | endpoint=%s | bucket=%s",
                    self.endpoint, self.bucket,
                )
                return None
        return self._client

    async def load_text(self, locator: str) -> str:
        client = await self._ensure_client()
        if client is None:
            logger.info(
                "【对象存储】加载文本（降级模式）| locator=%s | endpoint=%s | bucket=%s",
                locator, self.endpoint, self.bucket,
            )
            return self._memory_objects.get(locator, locator)
        response = await asyncio.to_thread(client.get_object, self.bucket, locator)
        try:
            body = await asyncio.to_thread(response.read)
            return body.decode("utf-8")
        finally:
            response.close()
            response.release_conn()

    async def load_bytes(self, locator: str) -> bytes:
        """Download raw bytes from S3-compatible object storage. Falls back to UTF-8 encoding of cached text in memory mode."""
        client = await self._ensure_client()
        if client is None:
            cached = self._memory_objects.get(locator, "")
            return cached.encode("utf-8") if isinstance(cached, str) else cached
        response = await asyncio.to_thread(client.get_object, self.bucket, locator)
        try:
            return await asyncio.to_thread(response.read)
        finally:
            response.close()
            response.release_conn()

    async def load_file(self, locator: str, suffix: str = "") -> Path:
        """流式下载对象到本地临时文件，返回路径（大文件解析用，避免整份字节常驻内存）。

        调用方负责在使用完成后删除返回的临时文件；下载失败时本方法自行清理。
        """
        fd, tmp_path = tempfile.mkstemp(prefix="airag-ingest-", suffix=suffix or ".bin")
        os.close(fd)
        target = Path(tmp_path)
        try:
            client = await self._ensure_client()
            if client is None:
                cached = self._memory_objects.get(locator, "")
                data = cached.encode("utf-8") if isinstance(cached, str) else cached
                await asyncio.to_thread(target.write_bytes, data)
                return target
            response = await asyncio.to_thread(client.get_object, self.bucket, locator)
            try:
                def _copy() -> None:
                    with target.open("wb") as out:
                        while True:
                            chunk = response.read(1024 * 1024)
                            if not chunk:
                                break
                            out.write(chunk)

                await asyncio.to_thread(_copy)
            finally:
                response.close()
                response.release_conn()
            return target
        except Exception:
            target.unlink(missing_ok=True)
            raise

    async def save_text(self, locator: str, content: str) -> str:
        client = await self._ensure_client()
        if client is None:
            self._memory_objects[locator] = content
            return locator
        payload = content.encode("utf-8")
        await asyncio.to_thread(
            client.put_object,
            self.bucket,
            locator,
            BytesIO(payload),
            len(payload),
            content_type="text/plain; charset=utf-8",
        )
        return locator

    async def save_bytes(self, locator: str, data: bytes, content_type: str = "application/octet-stream") -> str:
        """保存二进制对象（如从 PDF/PPT 抽取的图片）到 S3 兼容对象存储。

        与 save_text 对称：内存模式存字节字典，对象存储模式走 put_object。
        返回 locator（object_key），便于调用方直接写入 chunk payload。
        """
        client = await self._ensure_client()
        if client is None:
            self._memory_objects[locator] = data
            return locator
        await asyncio.to_thread(
            client.put_object,
            self.bucket,
            locator,
            BytesIO(data),
            len(data),
            content_type=content_type,
        )
        return locator

    async def get_presigned_url(self, object_key: str, expires: int = 3600) -> str:
        """生成 S3 预签名 URL，供前端直接访问图片等对象（无需鉴权）。

        Args:
            object_key: 对象路径，如 "raw/abc123/image.png"
            expires: URL 有效期（秒），默认 1 小时

        Returns:
            预签名 GET URL；内存模式或失败时返回原始 object_key
        """
        client = await self._ensure_client()
        if client is None:
            logger.warning(
                "【对象存储】内存模式，无法生成预签名URL | object_key=%s",
                object_key,
            )
            return object_key
        try:
            # minio SDK 7.x 起 expires 必须是 timedelta；旧版接受 int。
            # 兼容两种：先试 timedelta，失败回退 int。
            try:
                url = await asyncio.to_thread(
                    client.presigned_get_object,
                    self.bucket,
                    object_key,
                    expires=timedelta(seconds=expires),
                )
            except AttributeError:
                url = await asyncio.to_thread(
                    client.presigned_get_object,
                    self.bucket,
                    object_key,
                    expires=expires,
                )
            logger.debug(
                "【对象存储】预签名URL已生成 | object_key=%s | expires=%ds",
                object_key, expires,
            )
            return url
        except Exception:
            logger.exception(
                "【对象存储】生成预签名URL失败 | object_key=%s",
                object_key,
            )
            return object_key


def _build_qdrant_condition(clause: dict) -> qdrant_models.FieldCondition | qdrant_models.Filter:
    """将 filter_translator 输出的一层或多层子句转为 Qdrant 模型对象。

    单个 FieldCondition 字典（有 "key" 字段）→ FieldCondition；
    嵌套 Filter 字典（有 "must" / "must_not" / "should" 字段）→ Filter。
    后者由 _build_qdrant_ext_attrs_condition 在 2+ extAttrs key 时产生。
    """
    # 嵌套 Filter（如 {"must": [{"key": "ext_attrs.severity", "match": {...}}, ...]}）
    if "must" in clause or "must_not" in clause or "should" in clause:
        sub_filter: dict[str, list] = {}
        for cond_key in ("must", "must_not", "should"):
            sub_clauses = clause.get(cond_key)
            if sub_clauses:
                sub_filter[cond_key] = [
                    _build_qdrant_condition(c) for c in sub_clauses
                ]
        return qdrant_models.Filter(**sub_filter)
    # 叶子 FieldCondition（有 "key" 字段）
    return qdrant_models.FieldCondition(**clause)


class QdrantClient:
    def __init__(
        self,
        url: str = "http://localhost:6333",
        collection: str = "rag-chunk",
        vector_size: int = 1024,
        distance: str = "COSINE",
        api_key: str | None = None,
        timeout_ms: int = 3000,
        enabled: bool = False,
        entity_collection: str = "rag-entity",
        allow_memory_fallback: bool = False,
    ) -> None:
        self.url = url
        self.collection = collection
        self.entity_collection = entity_collection
        self.vector_size = vector_size
        self.distance = distance
        self.api_key = api_key
        self.timeout_ms = timeout_ms
        self.enabled = enabled
        self.allow_memory_fallback = allow_memory_fallback
        # 配置禁用时走内存模式：不建立远程连接，读写方法直接降级返回
        self._memory_mode = not enabled
        self._client: RawQdrantClient | None = None

    async def close(self) -> None:
        client = self._client
        self._client = None
        if client is not None:
            await asyncio.to_thread(client.close)

    async def _ensure_client(self) -> RawQdrantClient | None:
        if self._memory_mode:
            return None
        if self._client is not None:
            return self._client
        client = RawQdrantClient(url=self.url, api_key=self.api_key, timeout=self.timeout_ms / 1000)
        try:
            await asyncio.to_thread(self._ensure_collection, client)
            # 实体向量集合（GraphRAG 实体锚定检索用）
            await asyncio.to_thread(self._ensure_entity_collection, client)
        except Exception as exc:
            logger.exception(
                "【Qdrant】collection 初始化异常 | url=%s | error_type=%s | error=%s",
                self.url,
                type(exc).__name__,
                str(exc)[:500],
            )
            try:
                await asyncio.to_thread(client.close)
            except Exception:
                logger.exception("【Qdrant】初始化失败后的客户端关闭异常 | url=%s", self.url)
            # 初始化失败后不再返回坏 client，统一进入受控降级/异常分支，避免后续对失败连接发起写请求
            self.enabled = False
            self._memory_mode = True
            return None
        self._client = client
        logger.info("【Qdrant】客户端初始化 | url=%s | collection=%s | entity_collection=%s",
                    self.url, self.collection, self.entity_collection)
        return client

    def _ensure_collection(self, client: RawQdrantClient) -> None:
        """确保 collection 存在，自动管理 alias。

        策略（由简到繁）：
        1. alias self.collection 已存在 → 直接复用（未来 reindex 切换后生效）
        2. collection 同名存在 → 直接复用（兼容已有部署）
        3. 都不存在 → 创建 {collection}-v1 + alias {collection}
        """
        # 1. 先检查 alias 或同名 collection 是否已存在
        if client.collection_exists(self.collection):
            logger.info("【Qdrant】collection/alias 已存在: %s", self.collection)
            return

        # 2. 都不存在 → 创建 v1 + alias
        v1_name = f"{self.collection}-v1"
        self._ensure_collection_by_name(client, v1_name)
        self._create_alias(client, v1_name, self.collection)
        logger.info("【Qdrant】初始化完成 | collection=%s | alias=%s", v1_name, self.collection)

    def _create_alias(self, client: RawQdrantClient, collection_name: str, alias_name: str) -> None:
        """为指定 collection 创建 alias，供二期 reindex 版本切换使用。"""
        client.update_collection_aliases(
            change_aliases_operations=[
                qdrant_models.CreateAliasOperation(
                    create_alias=qdrant_models.CreateAlias(
                        collection_name=collection_name,
                        alias_name=alias_name,
                    )
                )
            ],
        )
        logger.info("【Qdrant】alias 已创建 | %s → %s", alias_name, collection_name)

    def _swap_alias(self, client: RawQdrantClient, alias_name: str, new_collection: str,
                    old_collection: str = "") -> None:
        """原子性切换 alias：CreateAlias(new) + DeleteAlias(old) 在一次请求中完成。

        Qdrant update_collection_aliases 是原子操作：先 Create 再 Delete，
        如果 Create 失败则整个操作回滚。两个步骤在同一个 API 调用中执行。
        """
        actions = [
            qdrant_models.CreateAliasOperation(
                create_alias=qdrant_models.CreateAlias(
                    collection_name=new_collection,
                    alias_name=alias_name,
                )
            )
        ]
        if old_collection:
            actions.append(
                qdrant_models.DeleteAliasOperation(
                    delete_alias=qdrant_models.DeleteAlias(
                        alias_name=alias_name,
                    )
                )
            )
        client.update_collection_aliases(change_aliases_operations=actions)
        logger.info(
            "【Qdrant】alias 原子切换 | %s → %s | 旧collection=%s",
            alias_name, new_collection, old_collection or "（无）",
        )

    async def switch_version(self, version_suffix: str) -> bool:
        """原子性切换到带版本后缀的新 collection。

        流程：
        1. 确保新 collection 存在且非空（空集合禁止切换，避免切过去查不到数据）
        2. 若 alias 名被同名「实体 collection」占用（历史手工修复遗留），先自愈：
           把实体 collection 的数据复制到 {collection}-v1，删实体 collection，
           再建 alias → {collection}-v1，之后才走正常 alias 切换
        3. 原子性删除旧 alias + 创建新 alias
        4. 切换后查询通过 alias (self.collection) 自动指向新 collection

        Args:
            version_suffix: 版本后缀，如 "-v20260806120000"

        Returns:
            True 表示切换成功
        """
        client = await self._ensure_client()
        if client is None:
            return False
        new_collection = f"{self.collection}{version_suffix}"

        # 确保新 collection 存在
        try:
            await asyncio.to_thread(self._ensure_collection_by_name, client, new_collection)
        except Exception:
            logger.exception("【Qdrant】版本切换失败：新 collection 不存在 | collection=%s", new_collection)
            return False

        # 空集合禁止切换：切过去会让所有检索落空
        try:
            info = await asyncio.to_thread(client.get_collection, new_collection)
            points_count = int(getattr(info, "points_count", 0) or 0)
        except Exception:
            points_count = -1
        if points_count == 0:
            logger.error("【Qdrant】版本切换中止：新 collection 为空 | collection=%s", new_collection)
            return False

        # alias 自愈：同名实体 collection 会阻止 CreateAlias（alias 与 collection 不能同名）。
        await asyncio.to_thread(self._heal_alias_from_real_collection, client)

        # 找到旧 alias 指向的 collection
        old_collection = ""
        try:
            aliases = await asyncio.to_thread(client.get_collection_aliases, self.collection)
            old_collection = aliases.get("collection_name", "") if aliases else ""
        except Exception:
            logger.warning("【Qdrant】获取旧 alias 信息失败，继续切换")

        # 原子性切换
        await asyncio.to_thread(self._swap_alias, client, self.collection, new_collection, old_collection)
        logger.info(
            "【Qdrant】版本切换完成 | alias=%s | version=%s | 新collection=%s",
            self.collection, version_suffix, new_collection,
        )
        return True

    def _heal_alias_from_real_collection(self, client: RawQdrantClient) -> None:
        """若 self.collection 是实体 collection 而非 alias，迁移为 alias 形式。

        历史手工修复曾把向量直接 upsert 进名为 rag-chunk 的实体 collection，
        导致后续 CreateAlias 因同名冲突失败。这里在切换 alias 前自愈：
        1. 复制实体 collection 的点到 {collection}-v1（幂等；已存在则跳过复制）
        2. 删除实体 collection（数据在 v1 中已确认存在）
        3. 建立 alias {collection} → {collection}-v1
        """
        collections = {item.name for item in client.get_collections().collections}
        if self.collection not in collections:
            return  # 不是实体 collection，无需自愈
        # alias 与 collection 不能同名；此处能列举到同名 collection 说明它确为实体
        v1_name = f"{self.collection}-v1"
        v1_exists = v1_name in collections
        if not v1_exists:
            # 逐页复制所有点到 v1，避免一次性拉全量
            self._ensure_collection_by_name(client, v1_name)
            offset = None
            copied = 0
            while True:
                points, next_offset = client.scroll(
                    collection_name=self.collection,
                    limit=256,
                    offset=offset,
                    with_payload=True,
                    with_vectors=True,
                )
                if points:
                    client.upsert(collection_name=v1_name, points=points)
                    copied += len(points)
                if next_offset is None or not points:
                    break
                offset = next_offset
            logger.info("【Qdrant】alias 自愈：实体 collection 数据已复制到 %s | points=%d", v1_name, copied)
        else:
            v1_info = client.get_collection(v1_name)
            if int(getattr(v1_info, "points_count", 0) or 0) == 0:
                logger.error("【Qdrant】alias 自愈中止：%s 为空，拒绝删除实体 collection", v1_name)
                return

        client.delete_collection(self.collection)
        self._create_alias(client, v1_name, self.collection)
        logger.info("【Qdrant】alias 自愈完成 | alias=%s → %s", self.collection, v1_name)

    async def collection_exists(self, version_suffix: str) -> bool:
        """检查带版本后缀的 collection 是否存在。

        Args:
            version_suffix: 版本后缀，如 "-v20260806120000"

        Returns:
            True 表示 collection 存在
        """
        client = await self._ensure_client()
        if client is None:
            return False
        name = f"{self.collection}{version_suffix}"
        return await asyncio.to_thread(client.collection_exists, name)

    async def delete_collection(self, version_suffix: str) -> bool:
        """删除带版本后缀的 collection（用于版本切换后清理旧副本）。

        Args:
            version_suffix: 版本后缀

        Returns:
            True 表示删除成功
        """
        client = await self._ensure_client()
        if client is None:
            return False
        name = f"{self.collection}{version_suffix}"
        try:
            await asyncio.to_thread(client.delete_collection, name)
            logger.info("【Qdrant】collection 已删除 | collection=%s", name)
            return True
        except Exception:
            logger.exception("【Qdrant】删除 collection 失败 | collection=%s", name)
            return False

    def _ensure_collection_by_name(self, client: RawQdrantClient, name: str) -> None:
        collections = client.get_collections().collections
        if any(item.name == name for item in collections):
            return
        client.create_collection(
            collection_name=name,
            vectors_config=qdrant_models.VectorParams(
                size=self.vector_size,
                distance=getattr(qdrant_models.Distance, self.distance.upper(), qdrant_models.Distance.COSINE),
            ),
        )

    async def ensure_dimension(self, dim: int) -> bool:
        """检查 collection 维度是否匹配。

        安全约束（2026-12-13）：本 collection（rag-chunk）被所有知识库共享，
        维度不匹配时**绝不删除重建**——那会清空其他知识库的向量数据。
        仅当 collection 尚不存在（current_dim=0）时用目标维度创建；
        已有数据但维度不符时记录 ERROR 并返回 False，由后续写入抛错让任务显性失败，
        提示运维统一 embedding 维度或走版本化重建，而非静默毁数据。
        """
        if dim < 384:
            logger.warning("【Qdrant】维度异常，跳过 | dim=%d (<384)", dim)
            return False
        client = await self._ensure_client()
        if client is None:
            return False
        try:
            info = await asyncio.to_thread(client.get_collection, self.collection)
            current_dim = (
                info.config.params.vectors.size
                if info.config and info.config.params and info.config.params.vectors
                else 0
            )
        except Exception:
            current_dim = 0
        if current_dim == dim:
            return False
        if current_dim > 0:
            # 已有数据且维度不一致：禁止删库，避免清空共享 collection 中其他 KB 的数据
            logger.error(
                "【Qdrant】维度不匹配，拒绝删库（共享 collection 保护）| collection=%s | "
                "现有维度=%d | 期望维度=%d。请统一 embedding 模型维度或走版本化重建，"
                "本次写入会因维度不符失败。",
                self.collection, current_dim, dim,
            )
            return False
        # collection 不存在：用目标维度初始化
        self.vector_size = dim
        self._ensure_collection_by_name(client, self.collection)
        logger.info("【Qdrant】Collection 首次创建 | collection=%s | dim=%d", self.collection, dim)
        return True

    async def upsert_chunks(self, chunks: list[dict], version_suffix: str = "") -> int:
        collection = self.collection if not version_suffix else f"{self.collection}{version_suffix}"
        client = await self._ensure_client()
        if client is None:
            if self.allow_memory_fallback:
                logger.warning("【Qdrant】不可用，内存降级跳过写入 | chunks=%d | collection=%s", len(chunks), collection)
                return 0
            raise StorageUnavailableError(f"Qdrant 不可用，无法写入 {len(chunks)} 个分块")
        if version_suffix:
            await asyncio.to_thread(self._ensure_collection_by_name, client, collection)
        points = []
        for chunk in chunks:
            # 用 chunk_id 的 UUID 哈希作为 point id，保证幂等覆盖写入
            # 自增 index 会导致同一 chunk 每次写入产生不同 point id，违背幂等原则
            chunk_id = chunk.get("chunk_id", "")
            point_id = uuid.uuid5(uuid.NAMESPACE_DNS, f"rag-chunk:{chunk_id}").hex
            payload = {
                "chunk_id": chunk_id,
                "item_id": str(chunk.get("item_id", "")),
                "kb_id": str(chunk.get("kb_id", "")),
                "title": chunk.get("title"),
                # item_title 供检索结果展示文档名；Java QdrantGateway 直接读该字段，
                # 缺失会导致向量通道召回的 hit.itemTitle 为 null（ES 通道正常）。
                "item_title": chunk.get("item_title", ""),
                "chunk_text": chunk.get("content") or chunk.get("chunk_text", ""),
                "chunk_type": chunk.get("chunk_type"),
                "chunk_no": chunk.get("chunk_no", 0),
                # 多版本：整数版本序号 + 生效标记。检索按 is_effective != 0 过滤，
                # 存量点无该字段时不受 must_not 排除，天然兼容。
                "version_no": chunk.get("version_no", 1),
                "is_effective": chunk.get("is_effective", 1),
            }
            if chunk.get("section_title"):
                payload["section_title"] = chunk["section_title"]
            if chunk.get("knowledge_type"):
                payload["knowledge_type"] = chunk["knowledge_type"]
            if chunk.get("embedding_model"):
                payload["embedding_model"] = chunk["embedding_model"]
            if chunk.get("embedding_version"):
                payload["embedding_version"] = chunk["embedding_version"]
            # 实际 embedding 输入文本的摘要，供 chunk 级增量精确匹配复用
            if chunk.get("embedding_text_digest"):
                payload["embedding_text_digest"] = chunk["embedding_text_digest"]
            if chunk.get("source_type"):
                payload["source_type"] = chunk["source_type"]
            if chunk.get("source_ref"):
                payload["source_ref"] = chunk["source_ref"]
            if chunk.get("source_url"):
                payload["source_url"] = chunk["source_url"]
            if chunk.get("image_url"):
                payload["image_url"] = chunk["image_url"]
            # 内嵌图片：存稳定 object_key（非预签名 URL，避免过期），查询时由 Java 动态签名。
            if chunk.get("image_object_key"):
                payload["image_object_key"] = chunk["image_object_key"]
            # source_page 用于图片与正文按页关联、前端分页预览
            if chunk.get("source_page"):
                payload["source_page"] = chunk["source_page"]
            # 团队归属冗余：与 kb_item_chunk.team_id 一致，供 teamIds 过滤直接命中向量 payload
            if chunk.get("team_id") is not None:
                payload["team_id"] = chunk["team_id"]
            # P1: 扩展属性，来自 kb_item.ext_attrs 业务字段
            ext_attrs = chunk.get("ext_attrs")
            if ext_attrs and isinstance(ext_attrs, dict):
                payload["ext_attrs"] = ext_attrs
            points.append(
                qdrant_models.PointStruct(
                    id=point_id,
                    vector=chunk.get("embedding") or [0.0] * self.vector_size,
                    payload=payload,
                )
            )
        await asyncio.to_thread(client.upsert, collection_name=collection, points=points)
        logger.info(
            "【Qdrant】写入 | chunks=%d | url=%s | collection=%s",
            len(chunks), self.url, collection,
        )
        return len(chunks)

    @staticmethod
    def _delete_result_count(result, requested_count: int) -> int:
        """Qdrant 删除接口不返回实际命中数，仅在操作完成后返回请求数。"""
        status = getattr(result, "status", None)
        status_value = getattr(status, "value", status)
        if status_value not in {"completed", "acknowledged"}:
            raise RuntimeError(f"Qdrant delete operation status: {status_value}")
        return requested_count

    async def set_effective_version(self, item_id: str, version_no: int) -> None:
        """把某 item 在 Qdrant 中的生效版本切到 version_no（就地改 payload，不重新向量化）。

        两阶段：先把该 item 所有点 is_effective=0，再把目标版本点 is_effective=1。
        存量点没有 is_effective 字段时，第一阶段会补上 0——这是切换动作的预期行为。
        """
        client = await self._ensure_client()
        if client is None:
            return
        try:
            await asyncio.to_thread(
                client.set_payload,
                collection_name=self.collection,
                payload={"is_effective": 0},
                points_selector=qdrant_models.FilterSelector(
                    filter=qdrant_models.Filter(
                        must=[qdrant_models.FieldCondition(
                            key="item_id", match=qdrant_models.MatchValue(value=str(item_id)),
                        )]
                    )
                ),
            )
            await asyncio.to_thread(
                client.set_payload,
                collection_name=self.collection,
                payload={"is_effective": 1},
                points_selector=qdrant_models.FilterSelector(
                    filter=qdrant_models.Filter(
                        must=[
                            qdrant_models.FieldCondition(
                                key="item_id", match=qdrant_models.MatchValue(value=str(item_id)),
                            ),
                            qdrant_models.FieldCondition(
                                key="version_no", match=qdrant_models.MatchValue(value=version_no),
                            ),
                        ]
                    )
                ),
            )
            logger.info("【Qdrant】生效版本切换完成 | item_id=%s | version_no=%s", item_id, version_no)
        except Exception:
            logger.exception("【Qdrant】生效版本切换失败 | item_id=%s | version_no=%s", item_id, version_no)

    async def delete_by_ids(self, chunk_ids: list[str]) -> int:
        """按 chunk_id 从 Qdrant 删除向量点。返回删除数量。用于双写回滚。"""
        if not chunk_ids:
            return 0
        client = await self._ensure_client()
        if client is None:
            return 0
        try:
            result = await asyncio.to_thread(
                client.delete,
                collection_name=self.collection,
                points_selector=qdrant_models.FilterSelector(
                    filter=qdrant_models.Filter(
                        must=[qdrant_models.FieldCondition(
                            key="chunk_id",
                            match=qdrant_models.MatchAny(any=chunk_ids),
                        )]
                    )
                ),
            )
            deleted = self._delete_result_count(result, len(chunk_ids))
            status = getattr(getattr(result, "status", None), "value", getattr(result, "status", None))
            logger.info("【Qdrant】删除向量 | 请求数=%d | operation_status=%s", len(chunk_ids), status)
            return deleted
        except Exception:
            logger.error("【Qdrant】删除操作失败")
            return 0

    async def delete_by_item_id(self, item_id: str, version_suffix: str = "") -> int:
        """按知识条目 ID 删除所有向量点。用于版本切换后清理旧版本副本。"""
        collection = self.collection if not version_suffix else f"{self.collection}{version_suffix}"
        client = await self._ensure_client()
        if client is None:
            return 0
        try:
            result = await asyncio.to_thread(
                client.delete,
                collection_name=collection,
                points_selector=qdrant_models.FilterSelector(
                    filter=qdrant_models.Filter(
                        must=[qdrant_models.FieldCondition(
                            key="item_id",
                            match=qdrant_models.MatchValue(value=str(item_id)),
                        )]
                    )
                ),
            )
            self._delete_result_count(result, 0)
            status = getattr(getattr(result, "status", None), "value", getattr(result, "status", None))
            logger.info("【Qdrant】按item_id删除完成 | item_id=%s | collection=%s | operation_status=%s",
                        item_id, collection, status)
            return 0
        except Exception:
            logger.error("【Qdrant】按item_id删除失败")
            return 0

    async def delete_orphan_points(self, batch_size: int = 256) -> int:
        """清理 payload 中缺少 item_id 的孤立向量点。

        历史遗留数据可能只有向量、没有 payload（item_id/kb_id/chunk_id 全空），
        这类点既无法按 item_id 删除，也会被所有带 kb_id/item_id 过滤的检索永远跳过。
        就地重建时调用本方法，把这些"僵尸点"一并清掉，避免与重建新数据共存导致重复。

        安全性：只删 payload 中 item_id 缺失或为空串的点；payload 完整的点一律不动。
        """
        client = await self._ensure_client()
        if client is None:
            return 0
        orphan_ids: list[str] = []
        offset = None
        try:
            while True:
                points, next_offset = await asyncio.to_thread(
                    client.scroll,
                    collection_name=self.collection,
                    limit=batch_size,
                    offset=offset,
                    with_payload=True,
                    with_vectors=False,
                )
                for point in points or []:
                    payload = getattr(point, "payload", None) or {}
                    item_id = payload.get("item_id") if isinstance(payload, dict) else None
                    if item_id is None or str(item_id).strip() == "":
                        orphan_ids.append(str(point.id))
                if next_offset is None or not points:
                    break
                offset = next_offset
            deleted = 0
            for i in range(0, len(orphan_ids), batch_size):
                batch = orphan_ids[i:i + batch_size]
                await asyncio.to_thread(
                    client.delete,
                    collection_name=self.collection,
                    points_selector=qdrant_models.PointIdsList(points=batch),
                )
                deleted += len(batch)
            if deleted:
                logger.warning("【Qdrant】孤立脏点已清理 | collection=%s | count=%d", self.collection, deleted)
            return deleted
        except Exception:
            logger.exception("【Qdrant】孤立脏点清理失败 | collection=%s", self.collection)
            return 0

    async def fetch_effective_vectors(
        self, item_id: str, embedding_model: str = "", embedding_version: str = ""
    ) -> dict[str, list[float]]:
        """读取指定 item 当前生效版本的文本向量基线，供 chunk 级增量复用。

        只复用 embedding_model / embedding_version 与本次任务完全一致的向量；
        模型或配置变更时不复用，避免旧向量被错误沿用。存量点缺少这两个字段时
        同样不复用，保证保守回退到全量 embedding。
        """
        client = await self._ensure_client()
        if client is None:
            return {}
        if not item_id or not embedding_model or not embedding_version:
            return {}
        result: dict[str, list[float]] = {}
        offset = None
        scroll_filter = qdrant_models.Filter(
            must=[qdrant_models.FieldCondition(
                key="item_id", match=qdrant_models.MatchValue(value=str(item_id)),
            )],
            must_not=[qdrant_models.FieldCondition(
                key="is_effective", match=qdrant_models.MatchValue(value=0),
            )],
        )
        try:
            while True:
                points, next_offset = await asyncio.to_thread(
                    client.scroll,
                    collection_name=self.collection,
                    scroll_filter=scroll_filter,
                    limit=256,
                    offset=offset,
                    with_payload=True,
                    with_vectors=True,
                )
                for point in points or []:
                    payload = point.payload or {}
                    if payload.get("chunk_type") == "image":
                        continue
                    if (payload.get("embedding_model") != embedding_model
                            or payload.get("embedding_version") != embedding_version):
                        continue
                    digest = payload.get("embedding_text_digest")
                    if not digest:
                        continue
                    vector = getattr(point, "vector", None)
                    # 命名向量场景不参与复用，保守回退全量
                    if not isinstance(vector, list) or not vector:
                        continue
                    result[digest] = vector
                if next_offset is None or not points:
                    break
                offset = next_offset
        except Exception:
            logger.exception("【Qdrant】读取生效向量基线失败 | item_id=%s", item_id)
            return {}
        return result

    async def count_points_by_item(self, item_id: str) -> int:
        """统计指定 item 在 Qdrant 中的向量点数，供一致性巡检使用。"""
        client = await self._ensure_client()
        if client is None:
            return 0
        try:
            result = await asyncio.to_thread(
                client.count,
                collection_name=self.collection,
                count_filter=qdrant_models.Filter(
                    must=[qdrant_models.FieldCondition(
                        key="item_id",
                        match=qdrant_models.MatchValue(value=str(item_id)),
                    )]
                ),
            )
            return result.count if result else 0
        except Exception:
            logger.error("【Qdrant】计数失败 | item_id=%s", item_id)
            return 0

    async def list_chunk_ids_by_item(self, item_id: str) -> list[str] | None:
        """列出指定 item 在 Qdrant 中的 chunk_id 集合，供集合级一致性巡检。

        返回 None 表示客户端不可用或调用失败（不可列举，调用方回退计数对比）。
        """
        client = await self._ensure_client()
        if client is None:
            return None
        try:
            scroll_filter = qdrant_models.Filter(
                must=[qdrant_models.FieldCondition(
                    key="item_id",
                    match=qdrant_models.MatchValue(value=str(item_id)),
                )]
            )
            chunk_ids: list[str] = []
            offset = None
            while True:
                points, next_offset = await asyncio.to_thread(
                    client.scroll,
                    collection_name=self.collection,
                    scroll_filter=scroll_filter,
                    limit=256,
                    offset=offset,
                    with_payload=["chunk_id"],
                    with_vectors=False,
                )
                for point in points or []:
                    payload = point.payload or {}
                    chunk_id = payload.get("chunk_id")
                    if chunk_id:
                        chunk_ids.append(str(chunk_id))
                if next_offset is None or not points:
                    break
                offset = next_offset
            return chunk_ids
        except Exception:
            logger.exception("【Qdrant】列举 chunk_id 失败 | item_id=%s", item_id)
            return None

    async def search_chunks(
        self,
        query_vector: list[float],
        kb_ids: list[str] | None,
        top_k: int = 10,
        extra_filter: dict | None = None,
    ) -> list[dict]:
        """
        Vector similarity search in Qdrant.
        Returns list of dicts with chunk_id, item_id, kb_id, title, chunk_text, score.
        Falls back to empty list on error or in memory mode.

        Args:
            extra_filter: dict with Qdrant Filter shape, e.g. {"must": [...]}.
                          Merged with kb_id filter via AND (both must match).
        """
        client = await self._ensure_client()
        if client is None:
            return []
        try:
            must_conditions = []
            if kb_ids:
                must_conditions.append(qdrant_models.FieldCondition(
                    key="kb_id",
                    match=qdrant_models.MatchAny(any=[str(k) for k in kb_ids]),
                ))
            # P1 新增：合并额外过滤条件（extAttrs / tags 等标准治理字段）
            if extra_filter and extra_filter.get("must"):
                for clause in extra_filter["must"]:
                    must_conditions.append(_build_qdrant_condition(clause))
            # 多版本隔离：排除历史版本（is_effective=0）。
            # 用 must_not == 0 而非 must == 1，是为了兼容存量点——它们没有该字段，
            # 不会被 "匹配 0" 命中，因而不会被排除，行为与升级前一致。
            effective_exclude = qdrant_models.FieldCondition(
                key="is_effective", match=qdrant_models.MatchValue(value=0),
            )
            filter_conditions = qdrant_models.Filter(
                must=must_conditions or None,
                must_not=[effective_exclude],
            )
            result = await asyncio.to_thread(
                client.query_points,
                collection_name=self.collection,
                query=query_vector,
                query_filter=filter_conditions,
                limit=top_k,
                with_payload=True,
            )
            hits = result.points if result else []
            return [
                {
                    "chunk_id": h.payload.get("chunk_id"),
                    "item_id": h.payload.get("item_id"),
                    "kb_id": h.payload.get("kb_id"),
                    "title": h.payload.get("title"),
                    "chunk_text": h.payload.get("chunk_text", ""),
                    "chunk_type": h.payload.get("chunk_type"),
                    "chunk_no": h.payload.get("chunk_no", 0),
                    "section_title": h.payload.get("section_title", ""),
                    "knowledge_type": h.payload.get("knowledge_type", ""),
                    "source_type": h.payload.get("source_type"),
                    "source_ref": h.payload.get("source_ref"),
                    "source_url": h.payload.get("source_url"),
                    "image_url": h.payload.get("image_url"),
                    "image_object_key": h.payload.get("image_object_key"),
                    "source_page": h.payload.get("source_page"),
                    "version_no": h.payload.get("version_no", 1),
                    "is_effective": h.payload.get("is_effective", 1),
                    "score": h.score,
                    "recall_source": "vector",
                }
                for h in hits
            ]
        except Exception:
            logger.error("【Qdrant】检索失败，返回空列表")
            return []

    # ── Entity Vector 方法（GraphRAG 实体锚定检索） ────────────────────────────

    def _ensure_entity_collection(self, client: RawQdrantClient) -> None:
        """确保实体向量 collection 存在。策略同 chunk collection：alias → 同名 → v1+alias。"""
        if client.collection_exists(self.entity_collection):
            logger.info("【Qdrant】entity collection/alias 已存在: %s", self.entity_collection)
            return
        v1_name = f"{self.entity_collection}-v1"
        self._ensure_collection_by_name(client, v1_name)
        self._create_alias(client, v1_name, self.entity_collection)
        logger.info("【Qdrant】entity collection 初始化完成 | collection=%s | alias=%s",
                    v1_name, self.entity_collection)

    async def upsert_entities(self, entities: list[dict]) -> int:
        """将实体向量写入 Qdrant entity collection。

        entities: [{"name": "OrderService", "type": "Service",
                    "description": "...", "kb_id": "kb-1",
                    "embedding": [0.1, 0.2, ...]}, ...]

        point id 基于 kb_id + entity_name + entity_type 的 UUID5，保证幂等。
        返回写入数量。
        """
        if not entities or not self.enabled:
            return 0
        # 过滤没有 embedding 的实体
        valid = [e for e in entities if e.get("embedding") and len(e["embedding"]) > 0]
        if not valid:
            logger.warning("【Qdrant】实体写入跳过：所有实体均无 embedding")
            return 0
        client = await self._ensure_client()
        points = []
        for ent in valid:
            eid = f"{ent.get('kb_id', '')}:{ent.get('name', '')}:{ent.get('type', '')}"
            point_id = uuid.uuid5(uuid.NAMESPACE_DNS, f"rag-entity:{eid}").hex
            payload = {
                "entity_name": ent.get("name", ""),
                "entity_type": ent.get("type", ""),
                "kb_id": str(ent.get("kb_id", "")),
                "description": ent.get("description", ""),
            }
            points.append(
                qdrant_models.PointStruct(
                    id=point_id,
                    vector=ent["embedding"],
                    payload=payload,
                )
            )
        await asyncio.to_thread(client.upsert, collection_name=self.entity_collection, points=points)
        logger.info("【Qdrant】实体向量写入 | entities=%d | collection=%s",
                    len(valid), self.entity_collection)
        return len(valid)

    async def search_entities(
        self,
        query_vector: list[float],
        kb_ids: list[str] | None,
        top_k: int = 20,
    ) -> list[dict]:
        """按向量相似度检索实体。返回实体元数据列表，按 score 降序。

        返回：[{"entity_name", "entity_type", "kb_id", "description", "score"}, ...]
        """
        if not query_vector or not self.enabled:
            return []
        client = await self._ensure_client()
        try:
            must_conditions = []
            if kb_ids:
                must_conditions.append(qdrant_models.FieldCondition(
                    key="kb_id",
                    match=qdrant_models.MatchAny(any=[str(k) for k in kb_ids]),
                ))
            query_filter = qdrant_models.Filter(must=must_conditions) if must_conditions else None
            result = await asyncio.to_thread(
                client.query_points,
                collection_name=self.entity_collection,
                query=query_vector,
                query_filter=query_filter,
                limit=top_k,
                with_payload=True,
            )
            hits = result.points if result else []
            return [
                {
                    "entity_name": h.payload.get("entity_name"),
                    "entity_type": h.payload.get("entity_type"),
                    "kb_id": h.payload.get("kb_id"),
                    "description": h.payload.get("description", ""),
                    "score": h.score,
                }
                for h in hits
            ]
        except Exception:
            logger.error("【Qdrant】实体检索失败，返回空列表")
            return []

    async def delete_entities_by_kb_id(self, kb_id: str) -> int:
        """按 kb_id 删除实体向量点。用于图谱重建时的清理。"""
        if not kb_id or not self.enabled:
            return 0
        client = await self._ensure_client()
        try:
            result = await asyncio.to_thread(
                client.delete,
                collection_name=self.entity_collection,
                points_selector=qdrant_models.FilterSelector(
                    filter=qdrant_models.Filter(
                        must=[qdrant_models.FieldCondition(
                            key="kb_id",
                            match=qdrant_models.MatchValue(value=str(kb_id)),
                        )]
                    )
                ),
            )
            self._delete_result_count(result, 0)
            status = getattr(getattr(result, "status", None), "value", getattr(result, "status", None))
            logger.info("【Qdrant】实体向量删除 | kb_id=%s | operation_status=%s", kb_id, status)
            return 0
        except Exception:
            logger.error("【Qdrant】实体向量删除失败 | kb_id=%s", kb_id)
            return 0

    async def delete_entities_by_ids(self, entities: list[dict]) -> int:
        """按实体 (kb_id, name, type) 删除 Qdrant entity collection 中的向量点。

        point id 与 upsert_entities 保持一致（uuid5 于 kb_id:name:type），保证幂等删除。
        """
        if not entities or not self.enabled:
            return 0
        point_ids = []
        for ent in entities:
            eid = f"{ent.get('kb_id', '')}:{ent.get('name', '')}:{ent.get('type', '')}"
            point_ids.append(uuid.uuid5(uuid.NAMESPACE_DNS, f"rag-entity:{eid}").hex)
        if not point_ids:
            return 0
        client = await self._ensure_client()
        try:
            result = await asyncio.to_thread(
                client.delete,
                collection_name=self.entity_collection,
                points_selector=qdrant_models.PointIdsList(points=point_ids),
            )
            deleted = self._delete_result_count(result, len(point_ids))
            status = getattr(getattr(result, "status", None), "value", getattr(result, "status", None))
            logger.info("【Qdrant】实体向量删除 | 请求数=%d | operation_status=%s", len(point_ids), status)
            return deleted
        except Exception as exc:
            logger.exception("【Qdrant】实体向量删除失败 | 请求数=%d", len(point_ids))
            raise StorageUnavailableError(
                f"Qdrant entity deletion failed for {len(point_ids)} points"
            ) from exc


class OpenSearchClient:
    def __init__(
        self,
        host: str = "localhost",
        port: int = 9200,
        chunk_index: str = "rag-chunk",
        username: str | None = None,
        password: str | None = None,
        use_ssl: bool = False,
        timeout_ms: int = 3000,
        enabled: bool = False,
        allow_memory_fallback: bool = False,
    ) -> None:
        self.host = host
        self.port = port
        self.chunk_index = chunk_index
        self.username = username
        self.password = password
        self.use_ssl = use_ssl
        self.timeout_ms = timeout_ms
        self.enabled = enabled
        self.allow_memory_fallback = allow_memory_fallback
        # 配置禁用时走内存模式：不建立远程连接，读写方法直接降级返回
        self._memory_mode = not enabled
        self._client: Elasticsearch | None = None

    async def _ensure_client(self) -> Elasticsearch | None:
        if self._memory_mode:
            return None
        if self._client is not None:
            return self._client
        
        scheme = "https" if self.use_ssl else "http"
        hosts = [f"{scheme}://{self.host}:{self.port}"]
        basic_auth = (self.username, self.password) if self.username and self.password else None
        
        # ES 8.7 标准初始化方式
        client = Elasticsearch(
            hosts=hosts,
            basic_auth=basic_auth,
            verify_certs=False,
            request_timeout=self.timeout_ms / 1000,
        )
        
        try:
            await asyncio.to_thread(self._ensure_index, client)
        except Exception:
            logger.warning("【OpenSearch】索引初始化异常，将跳过索引写入 | host=%s:%d", self.host, self.port)
            # 初始化失败后不再返回坏 client，统一进入受控降级/异常分支
            self.enabled = False
            self._memory_mode = True
            return None
        self._client = client
        logger.info(
            "【OpenSearch】客户端初始化 | host=%s:%d | index=%s",
            self.host, self.port, self.chunk_index,
        )
        return self._client

    def _ensure_index(self, client: Elasticsearch) -> None:
        """确保索引存在，使用 v1+alias 模式以支持后续版本切换。

        策略：
        1. 如果 alias 已存在 → 已处于版本化模式，无需操作
        2. 如果原始 index 已存在（非 alias）→ 向后兼容，不修改
        3. 如果都不存在 → 创建 {name}-v1 + alias {name} → {name}-v1
        """
        # 1. 已处于版本化模式
        if client.indices.exists_alias(name=self.chunk_index):
            logger.debug("【OpenSearch】alias 已存在，跳过初始化 | alias=%s", self.chunk_index)
            return

        # 2. 向后兼容：原始索引已存在
        if client.indices.exists(index=self.chunk_index):
            logger.debug("【OpenSearch】索引已存在（非 alias 模式） | index=%s", self.chunk_index)
            return

        # 3. 全新创建：v1 + alias
        v1_name = f"{self.chunk_index}-v1"
        self._ensure_index_by_name(client, v1_name)
        try:
            client.indices.put_alias(index=v1_name, name=self.chunk_index)
            logger.info("【OpenSearch】alias 创建成功 | %s → %s", self.chunk_index, v1_name)
        except Exception:
            logger.warning("【OpenSearch】alias 创建失败，索引仍可使用 | alias=%s", self.chunk_index)

    def _ensure_index_by_name(self, client: Elasticsearch, name: str) -> None:
        """
        确保索引存在。统一按 ES 8.7 客户端能力处理。
        """
        if client.indices.exists(index=name):
            logger.debug("【OpenSearch】索引已存在 | index=%s", name)
            return

        # 中文检索字段：装了 IK 插件的集群用 ik_max_word 建索引、ik_smart 查询（词级 BM25）；
        # 未装 IK 的集群（如 OpenSearch）降级为 standard，届时中文按单字切分，仍可召回但精度下降。
        ik_text = {"type": "text", "analyzer": "ik_max_word", "search_analyzer": "ik_smart"}
        standard_text = {"type": "text"}
        properties = {
            "chunk_id": {"type": "keyword"},
            "kb_id": {"type": "keyword"},
            "item_id": {"type": "keyword"},
            "title": dict(ik_text),
            "content": dict(ik_text),
            "chunk_text": dict(ik_text),
            "chunk_type": {"type": "keyword"},
            "code_entities": dict(ik_text),
            "heading_path": dict(ik_text),
            "tags": dict(ik_text),
            "source_type": {"type": "keyword"},
            "source_ref": {"type": "keyword"},
            "knowledge_type": {"type": "keyword"},
            # 团队归属冗余：long 类型与 teamIds 过滤的数值匹配（与 kb_item_chunk.team_id 同源）
            "team_id": {"type": "long"},
            "section_title": dict(ik_text),
            "item_title": dict(ik_text),
            "source_url": {"type": "keyword"},
            "embedding_model": {"type": "keyword"},
            "image_url": {"type": "keyword"},
            "image_object_key": {"type": "keyword"},
            "source_page": {"type": "integer"},
            # 多版本：整数版本序号 + 生效标记（integer 便于 term/range 查询）
            "version_no": {"type": "integer"},
            "is_effective": {"type": "integer"},
        }

        # 创建索引（如果不存在）
        try:
            client.indices.create(index=name, mappings={"properties": properties})
            logger.info("【OpenSearch】索引创建成功（IK 分词） | index=%s", name)
        except Exception as create_error:
            error_str = str(create_error).lower()
            if any(msg in error_str for msg in ["already exists", "resource_already_exists", "400", "index already"]):
                # 并发场景下可能已被其他实例创建；也可能是 analyzer 不存在导致的 400，需区分。
                # 若确认是 IK analyzer 缺失，降级为 standard 重建。
                if "analyzer" in error_str and "ik_" in error_str:
                    fallback = {k: (dict(standard_text) if v.get("analyzer") else v) for k, v in properties.items()}
                    try:
                        client.indices.create(index=name, mappings={"properties": fallback})
                        logger.warning("【OpenSearch】IK analyzer 不可用，索引以 standard 创建 | index=%s", name)
                        return
                    except Exception:
                        pass
                logger.info("【OpenSearch】索引已存在，继续执行 | index=%s", name)
            else:
                logger.error("【OpenSearch】创建索引失败 | index=%s | error=%s", name, str(create_error))
                raise

    async def switch_version(self, version_suffix: str) -> bool:
        """原子性切换 ES/OpenSearch 索引 alias 到带版本后缀的新索引。

        使用 _update_aliases 原子操作（add + remove 在单次请求中完成）：
        1. 找到旧 alias 当前指向的索引
        2. 确保新索引（{name}{version_suffix}）存在
        3. 原子性 add(new) + remove(old)
        4. 切换后查询通过 alias（self.chunk_index）自动指向新索引

        Args:
            version_suffix: 版本后缀，如 "-v20260806120000"

        Returns:
            True 表示切换成功
        """
        client = await self._ensure_client()
        if client is None:
            return False
        new_index = f"{self.chunk_index}{version_suffix}"

        # 找到旧 alias 当前指向的索引
        old_index = ""
        try:
            alias_info = await asyncio.to_thread(
                client.indices.get_alias, index=self.chunk_index
            )
            if alias_info and isinstance(alias_info, dict):
                old_index = list(alias_info.keys())[0] if alias_info else ""
        except Exception:
            # 不存在 alias（向后兼容：当前 alias 名就是原始索引名）
            old_index = self.chunk_index

        # 确保新索引存在
        if not await asyncio.to_thread(client.indices.exists, index=new_index):
            logger.error("【OpenSearch】版本切换失败：新索引不存在 | index=%s", new_index)
            return False

        # 原子性 alias 切换：先 add 后 remove
        actions = {"actions": [
            {"add": {"index": new_index, "alias": self.chunk_index}},
        ]}
        if old_index and old_index != new_index:
            actions["actions"].append(
                {"remove": {"index": old_index, "alias": self.chunk_index}}
            )

        try:
            await asyncio.to_thread(
                client.indices.update_aliases, body=actions
            )
        except Exception as e:
            logger.exception("【OpenSearch】alias 切换失败 | new=%s | old=%s", new_index, old_index)
            return False

        logger.info(
            "【OpenSearch】版本切换完成 | alias=%s | new=%s | old=%s",
            self.chunk_index, new_index, old_index or "（无）",
        )
        return True

    async def index_exists(self, version_suffix: str = "") -> bool:
        """检查带版本后缀的索引是否存在。

        Args:
            version_suffix: 版本后缀，如 "-v20260806120000"，空字符串表示当前索引

        Returns:
            True 表示索引存在
        """
        client = await self._ensure_client()
        if client is None:
            return False
        name = f"{self.chunk_index}{version_suffix}" if version_suffix else self.chunk_index
        return await asyncio.to_thread(client.indices.exists, index=name)

    async def delete_index(self, version_suffix: str) -> bool:
        """删除带版本后缀的索引（用于版本切换后清理旧副本）。

        Args:
            version_suffix: 版本后缀

        Returns:
            True 表示删除成功
        """
        client = await self._ensure_client()
        if client is None:
            return False
        name = f"{self.chunk_index}{version_suffix}"
        try:
            await asyncio.to_thread(client.indices.delete, index=name)
            logger.info("【OpenSearch】索引已删除 | index=%s", name)
            return True
        except Exception:
            logger.exception("【OpenSearch】删除索引失败 | index=%s", name)
            return False

    async def index_chunks(self, chunks: list[dict], version_suffix: str = "") -> int:
        index = self.chunk_index if not version_suffix else f"{self.chunk_index}{version_suffix}"
        client = await self._ensure_client()
        if client is None:
            if self.allow_memory_fallback:
                logger.warning("【OpenSearch】不可用，内存降级跳过写入 | chunks=%d | index=%s", len(chunks), index)
                return 0
            raise StorageUnavailableError(f"OpenSearch 不可用，无法写入 {len(chunks)} 个分块")
        if version_suffix:
            await asyncio.to_thread(self._ensure_index_by_name, client, index)
        # 中文分词交给 ES 侧 IK analyzer（ik_max_word 建 / ik_smart 查），不再在 Python 侧预生成 token 字段。
        actions = [
            {
                "_op_type": "index",
                "_index": index,
                "_id": chunk["chunk_id"],
                "_source": {
                    "chunk_id": chunk.get("chunk_id"),
                    "item_id": str(chunk.get("item_id", "")),
                    "kb_id": str(chunk.get("kb_id", "")),
                    "title": chunk.get("title"),
                    "chunk_text": chunk.get("content") or chunk.get("chunk_text", ""),
                    "content": chunk.get("content") or chunk.get("chunk_text", ""),
                    "chunk_type": chunk.get("chunk_type"),
                    "chunk_no": chunk.get("chunk_no", 0),
                    "embedding_model": chunk.get("embedding_model", ""),
                    "embedding_version": chunk.get("embedding_version", ""),
                    "source_type": chunk.get("source_type", ""),
                    "source_ref": chunk.get("source_ref", ""),
                    "source_url": chunk.get("source_url", ""),
                    "section_title": chunk.get("section_title", ""),
                    "knowledge_type": chunk.get("knowledge_type", ""),
                    "team_id": chunk.get("team_id"),
                    "item_title": chunk.get("item_title", "") or chunk.get("title", ""),
                    "total_chunks_in_doc": chunk.get("total_chunks_in_doc", 0),
                    "version_no": chunk.get("version_no", 1),
                    # 扩展元数据字段（code_entity_extraction / metadata_extraction 产出）
                    "code_entities": chunk.get("code_entities", []),
                    "heading_path": chunk.get("heading_path", ""),
                    "tags": chunk.get("tags", []),
                    # P1: 扩展属性，来自 kb_item.ext_attrs 业务字段
                    "ext_attrs": chunk.get("ext_attrs") if isinstance(chunk.get("ext_attrs"), dict) else {},
                    "image_url": chunk.get("image_url", ""),
                    "image_object_key": chunk.get("image_object_key", ""),
                    "source_page": chunk.get("source_page", 0),
                    # 多版本：与 Qdrant payload 对齐；缺省生效，兼容存量 chunk
                    "is_effective": chunk.get("is_effective", 1),
                },
            }
            for chunk in chunks
        ]
        await asyncio.to_thread(bulk, client, actions, request_timeout=self.timeout_ms / 1000)
        logger.info(
            "【OpenSearch】写入 | chunks=%d | host=%s:%d | index=%s",
            len(chunks), self.host, self.port, index,
        )
        return len(chunks)

    async def delete_by_ids(self, chunk_ids: list[str]) -> int:
        """按 chunk_id 从 Elasticsearch 删除文档。返回删除数量。用于双写回滚。"""
        if not chunk_ids:
            return 0
        client = await self._ensure_client()
        if client is None:
            return 0
        try:
            result = await asyncio.to_thread(
                client.delete_by_query,
                index=self.chunk_index,
                query={"terms": {"chunk_id": chunk_ids}},
                refresh=True,
            )
            deleted = result.get("deleted", 0) if isinstance(result, dict) else 0
            logger.info("【OpenSearch】按chunk_id删除完成 | requested=%d | deleted=%d", len(chunk_ids), deleted)
            return deleted
        except Exception:
            logger.error("【OpenSearch】删除操作失败")
            return 0

    async def delete_by_item_id(self, item_id: str, version_suffix: str = "") -> int:
        """按知识条目 ID 删除所有索引文档。用于版本切换后清理旧版本副本。"""
        index = self.chunk_index if not version_suffix else f"{self.chunk_index}{version_suffix}"
        client = await self._ensure_client()
        if client is None:
            return 0
        try:
            result = await asyncio.to_thread(
                client.delete_by_query,
                index=index,
                query={"term": {"item_id": str(item_id)}},
                refresh=True,
            )
            deleted = result.get("deleted", 0) if isinstance(result, dict) else 0
            logger.info("【OpenSearch】按item_id删除完成 | item_id=%s | index=%s | deleted=%d",
                        item_id, index, deleted)
            return deleted
        except Exception:
            logger.error("【OpenSearch】按item_id删除失败")
            return 0

    async def set_effective_version(self, item_id: str, version_no: int) -> None:
        """把某 item 在 OpenSearch 中的生效版本切到 version_no（update_by_query，不重新索引）。"""
        client = await self._ensure_client()
        if client is None:
            return
        try:
            await asyncio.to_thread(
                client.update_by_query,
                index=self.chunk_index,
                query={"term": {"item_id": str(item_id)}},
                script={"source": "ctx._source.is_effective = 0", "lang": "painless"},
                refresh=True,
            )
            await asyncio.to_thread(
                client.update_by_query,
                index=self.chunk_index,
                query={"bool": {"must": [
                    {"term": {"item_id": str(item_id)}},
                    {"term": {"version_no": version_no}},
                ]}},
                script={"source": "ctx._source.is_effective = 1", "lang": "painless"},
                refresh=True,
            )
            logger.info("【OpenSearch】生效版本切换完成 | item_id=%s | version_no=%s", item_id, version_no)
        except Exception:
            logger.exception("【OpenSearch】生效版本切换失败 | item_id=%s | version_no=%s", item_id, version_no)

    async def count_docs_by_item(self, item_id: str) -> int:
        """统计指定 item 在 OpenSearch 中的文档数，供一致性巡检使用。"""
        client = await self._ensure_client()
        if client is None:
            return 0
        try:
            resp = await asyncio.to_thread(
                client.count,
                index=self.chunk_index,
                query={"term": {"item_id": str(item_id)}},
                request_timeout=self.timeout_ms / 1000,
            )
            return resp.get("count", 0)
        except Exception:
            logger.error("【OpenSearch】计数失败 | item_id=%s", item_id)
            return 0

    async def list_chunk_ids_by_item(self, item_id: str, limit: int = 5000) -> list[str] | None:
        """列出指定 item 在 OpenSearch 中的 chunk_id 集合，供集合级一致性巡检。

        单次最多取 ``limit`` 条；文档数超过上限时返回 None（不可全量列举，
        调用方回退为计数对比）。客户端不可用或调用失败同样返回 None。
        """
        client = await self._ensure_client()
        if client is None:
            return None
        try:
            resp = await asyncio.to_thread(
                client.search,
                index=self.chunk_index,
                query={"term": {"item_id": str(item_id)}},
                size=limit,
                source=["chunk_id"],
                request_timeout=self.timeout_ms / 1000,
            )
            hits_block = resp.get("hits", {})
            total = hits_block.get("total", 0)
            total_value = total.get("value", 0) if isinstance(total, dict) else total
            if int(total_value or 0) > limit:
                logger.warning(
                    "【OpenSearch】chunk_id 列举超过上限，跳过集合级对比 | item_id=%s | total=%s | limit=%d",
                    item_id, total_value, limit,
                )
                return None
            chunk_ids: list[str] = []
            for hit in hits_block.get("hits", []) or []:
                chunk_id = (hit.get("_source") or {}).get("chunk_id")
                if chunk_id:
                    chunk_ids.append(str(chunk_id))
            return chunk_ids
        except Exception:
            logger.exception("【OpenSearch】列举 chunk_id 失败 | item_id=%s", item_id)
            return None

    async def search_chunks(
        self,
        query: str,
        kb_ids: list[str] | None,
        top_k: int = 10,
        field_boosts: dict[str, float] | None = None,
        extra_filters: list[dict] | None = None,
    ) -> list[dict]:
        """BM25 keyword search with optional per-field boost and extra filters.
        
        Args:
            field_boosts: e.g. {"chunk_text": 1.0, "title": 2.0, "code_entities": 3.0}
            extra_filters: additional ES filter clauses (e.g. doc_type, confidence)
        """
        client = await self._ensure_client()
        if client is None:
            return []
        try:
            if field_boosts:
                fields = [f"{field}^{boost}" for field, boost in field_boosts.items()]
            else:
                fields = ["chunk_text", "title"]
            must_clauses: list = [
                {"multi_match": {"query": query, "fields": fields, "type": "best_fields"}}
            ]
            if kb_ids:
                must_clauses.append({"terms": {"kb_id": [str(k) for k in kb_ids]}})
            if extra_filters:
                must_clauses.extend(extra_filters)
            # 多版本隔离：排除历史版本（is_effective=0）。用 must_not 而非 must==1，
            # 兼容存量文档（无该字段时不会被 term 0 命中，因而保留）。
            effective_exclude = {"term": {"is_effective": 0}}
            resp = await asyncio.to_thread(
                client.search,
                index=self.chunk_index,
                query={"bool": {"must": must_clauses, "must_not": [effective_exclude]}},
                size=top_k,
                source=["chunk_id", "item_id", "kb_id", "title", "chunk_text", "chunk_type", "chunk_no", "section_title", "knowledge_type", "source_type", "source_ref", "source_url", "image_url", "code_entities", "heading_path", "tags", "version_no", "is_effective"],
                request_timeout=self.timeout_ms / 1000,
            )
            hits = resp.get("hits", {}).get("hits", [])
            return [
                {
                    "chunk_id": h["_source"].get("chunk_id"),
                    "item_id": h["_source"].get("item_id"),
                    "kb_id": h["_source"].get("kb_id"),
                    "title": h["_source"].get("title"),
                    "chunk_text": h["_source"].get("chunk_text", ""),
                    "chunk_type": h["_source"].get("chunk_type"),
                    "chunk_no": h["_source"].get("chunk_no", 0),
                    "section_title": h["_source"].get("section_title", ""),
                    "knowledge_type": h["_source"].get("knowledge_type", ""),
                    "source_type": h["_source"].get("source_type", ""),
                    "source_ref": h["_source"].get("source_ref", ""),
                    "source_url": h["_source"].get("source_url", ""),
                    "image_url": h["_source"].get("image_url", ""),
                    "version_no": h["_source"].get("version_no", 1),
                    "is_effective": h["_source"].get("is_effective", 1),
                    "score": h.get("_score", 0.0),
                    "recall_source": "bm25",
                }
                for h in hits
            ]
        except Exception:
            logger.error("【OpenSearch】检索失败，返回空列表")
            return []

    async def search_by_title(
        self,
        query: str,
        kb_ids: list[str] | None,
        top_k: int = 10,
        field_boosts: dict[str, float] | None = None,
        extra_filters: list[dict] | None = None,
    ) -> list[dict]:
        """Title-focused search: match on title/chunk_text fields with per-field boosts."""
        client = await self._ensure_client()
        if client is None:
            return []
        try:
            if field_boosts:
                should_clauses = [{"match": {field: {"query": query, "boost": boost}}} for field, boost in field_boosts.items()]
            else:
                should_clauses = [{"match": {"title": {"query": query, "boost": 2.0}}}]
            filter_clauses = []
            if kb_ids:
                filter_clauses.append({"terms": {"kb_id": [str(k) for k in kb_ids]}})
            if extra_filters:
                filter_clauses.extend(extra_filters)
            body = {
                "query": {
                    "bool": {
                        "must": should_clauses,
                        "filter": filter_clauses if filter_clauses else None,
                        "must_not": [{"term": {"is_effective": 0}}],
                    }
                },
                "size": top_k,
                "_source": ["chunk_id", "item_id", "kb_id", "title", "chunk_text", "chunk_type", "chunk_no", "section_title", "knowledge_type", "source_type", "source_ref", "source_url", "image_url", "code_entities", "heading_path", "tags", "version_no", "is_effective"],
            }
            resp = await asyncio.to_thread(
                client.search, index=self.chunk_index, body=body, request_timeout=self.timeout_ms / 1000
            )
            hits = resp.get("hits", {}).get("hits", [])
            return [
                {
                    "chunk_id": h["_source"].get("chunk_id"),
                    "item_id": h["_source"].get("item_id"),
                    "kb_id": h["_source"].get("kb_id"),
                    "title": h["_source"].get("title"),
                    "chunk_text": h["_source"].get("chunk_text", ""),
                    "chunk_type": h["_source"].get("chunk_type"),
                    "chunk_no": h["_source"].get("chunk_no", 0),
                    "section_title": h["_source"].get("section_title", ""),
                    "knowledge_type": h["_source"].get("knowledge_type", ""),
                    "source_type": h["_source"].get("source_type", ""),
                    "source_ref": h["_source"].get("source_ref", ""),
                    "source_url": h["_source"].get("source_url", ""),
                    "image_url": h["_source"].get("image_url", ""),
                    "version_no": h["_source"].get("version_no", 1),
                    "is_effective": h["_source"].get("is_effective", 1),
                    "score": h.get("_score", 0.0),
                    "recall_source": "title",
                }
                for h in hits
            ]
        except Exception:
            logger.error("【OpenSearch】标题检索失败，返回空列表")
            return []

    async def search_by_tags(
        self,
        query: str,
        kb_ids: list[str] | None,
        top_k: int = 10,
        extra_filters: list[dict] | None = None,
    ) -> list[dict]:
        """标签召回检索：在 tags 字段做 match（boost 2.0），标题作为次要兜底（boost 0.5）。

        与 Java OpenSearchGateway.searchByTags 对齐（设计依据 §3.9.6 独立标签召回管道）。
        """
        client = await self._ensure_client()
        if client is None:
            return []
        try:
            should_clauses = [
                {"match": {"tags": {"query": query, "boost": 2.0}}},
                {"match": {"title": {"query": query, "boost": 0.5}}},
            ]
            filter_clauses = []
            if kb_ids:
                filter_clauses.append({"terms": {"kb_id": [str(k) for k in kb_ids]}})
            if extra_filters:
                filter_clauses.extend(extra_filters)
            body = {
                "query": {
                    "bool": {
                        "should": should_clauses,
                        "minimum_should_match": 1,
                        "filter": filter_clauses if filter_clauses else None,
                        "must_not": [{"term": {"is_effective": 0}}],
                    }
                },
                "size": top_k,
                "_source": ["chunk_id", "item_id", "kb_id", "title", "chunk_text", "chunk_type", "chunk_no", "section_title", "knowledge_type", "source_type", "source_ref", "source_url", "image_url", "code_entities", "heading_path", "tags", "version_no", "is_effective"],
            }
            resp = await asyncio.to_thread(
                client.search, index=self.chunk_index, body=body, request_timeout=self.timeout_ms / 1000
            )
            hits = resp.get("hits", {}).get("hits", [])
            return [
                {
                    "chunk_id": h["_source"].get("chunk_id"),
                    "item_id": h["_source"].get("item_id"),
                    "kb_id": h["_source"].get("kb_id"),
                    "title": h["_source"].get("title"),
                    "chunk_text": h["_source"].get("chunk_text", ""),
                    "chunk_type": h["_source"].get("chunk_type"),
                    "chunk_no": h["_source"].get("chunk_no", 0),
                    "section_title": h["_source"].get("section_title", ""),
                    "knowledge_type": h["_source"].get("knowledge_type", ""),
                    "source_type": h["_source"].get("source_type", ""),
                    "source_ref": h["_source"].get("source_ref", ""),
                    "source_url": h["_source"].get("source_url", ""),
                    "image_url": h["_source"].get("image_url", ""),
                    "version_no": h["_source"].get("version_no", 1),
                    "is_effective": h["_source"].get("is_effective", 1),
                    "score": h.get("_score", 0.0),
                    "recall_source": "tag",
                }
                for h in hits
            ]
        except Exception:
            logger.error("【OpenSearch】标签检索失败，返回空列表")
            return []
