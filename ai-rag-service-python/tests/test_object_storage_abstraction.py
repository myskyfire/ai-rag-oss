"""S3 可替换抽象的单元测试：后端标识、配置映射、健康检查、密钥不泄露。"""

from types import SimpleNamespace

import pytest

from app.infra.storage import ObjectStorageClient


class _FakeS3Client:
    def __init__(self, exists: bool = True) -> None:
        self.exists = exists
        self.checked: list[str] = []

    def bucket_exists(self, bucket: str) -> bool:
        self.checked.append(bucket)
        return self.exists


def test_provider_is_read_from_env_and_overridable(monkeypatch):
    monkeypatch.setenv("OBJECT_STORAGE_TYPE", "rustfs")
    client = ObjectStorageClient(endpoint="http://rustfs:9000", enabled=True)
    assert client.provider == "rustfs"

    explicit = ObjectStorageClient(provider="seaweedfs", enabled=True)
    assert explicit.provider == "seaweedfs"


def test_describe_never_exposes_secret():
    client = ObjectStorageClient(
        endpoint="http://s3:9000",
        bucket="ai-rag",
        access_key="ak",
        secret_key="super-secret",
        provider="rustfs",
    )
    described = client.describe()
    assert described["provider"] == "rustfs"
    assert described["endpoint"] == "http://s3:9000"
    assert described["bucket"] == "ai-rag"
    assert "super-secret" not in str(described)
    assert "access_key" not in described


def test_from_settings_maps_all_s3_fields(monkeypatch):
    monkeypatch.delenv("OBJECT_STORAGE_TYPE", raising=False)
    settings = SimpleNamespace(
        object_storage=SimpleNamespace(
            endpoint="http://seaweedfs:8333",
            bucket="docs",
            access_key="ak",
            secret_key="sk",
            secure=True,
            enabled=True,
            storage_type="seaweedfs",
        )
    )
    client = ObjectStorageClient.from_settings(settings)
    assert client.provider == "seaweedfs"
    assert client.endpoint == "http://seaweedfs:8333"
    assert client.bucket == "docs"
    assert client.secure is True
    assert client.enabled is True


@pytest.mark.asyncio
async def test_health_check_probes_bucket_without_memory_fallback(monkeypatch):
    client = ObjectStorageClient(endpoint="http://rustfs:9000", bucket="ai-rag", enabled=True)
    fake = _FakeS3Client(exists=True)
    monkeypatch.setattr(client, "_build_client", lambda: fake)

    assert await client.health_check() is True
    assert fake.checked == ["ai-rag"]
    # 健康检查不应触发内存降级
    assert client._memory_mode is False
