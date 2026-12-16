import base64
import json

import pytest
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

from app.worker.sync.datasource_crypto import (
    DataSourceCredentialError,
    decrypt_credential_cipher,
)
from app.worker.sync.sync_orchestrator import SyncOrchestrator


class _Database:
    async def upsert_sync_item(self, item):
        return item

    async def push_pending_task(self, task):
        return None


def _credential_cipher(key: bytes, credentials: dict[str, str]) -> str:
    nonce = bytes(range(12))
    ciphertext = AESGCM(key).encrypt(
        nonce, json.dumps(credentials, separators=(",", ":")).encode("utf-8"), None
    )
    return "v1.{}.{}".format(
        base64.urlsafe_b64encode(nonce).rstrip(b"=").decode(),
        base64.urlsafe_b64encode(ciphertext).rstrip(b"=").decode(),
    )


def test_飞书凭据密文可解密(monkeypatch: pytest.MonkeyPatch):
    key = bytes(range(32))
    monkeypatch.setenv("RAG_DATASOURCE_CRYPTO_KEY", base64.b64encode(key).decode())

    credentials = decrypt_credential_cipher(
        _credential_cipher(key, {"appId": "cli_example", "appSecret": "secret"})
    )

    assert credentials == {"appId": "cli_example", "appSecret": "secret"}


def test_Confluence令牌密文可按token字段解密(monkeypatch: pytest.MonkeyPatch):
    key = bytes(range(32))
    monkeypatch.setenv("RAG_DATASOURCE_CRYPTO_KEY", base64.b64encode(key).decode())

    credentials = decrypt_credential_cipher(
        _credential_cipher(key, {"token": "confluence-secret"}),
        required_fields=("token",),
        label="Confluence",
    )

    assert credentials == {"token": "confluence-secret"}


def test_飞书凭据认证失败不泄露底层错误(monkeypatch: pytest.MonkeyPatch):
    key = bytes(range(32))
    monkeypatch.setenv("RAG_DATASOURCE_CRYPTO_KEY", base64.b64encode(key).decode())

    with pytest.raises(DataSourceCredentialError, match="unavailable or invalid"):
        decrypt_credential_cipher("v1.AAECAwQFBgcICQoL.AQ")


@pytest.mark.anyio
async def test_飞书缺少文档标识必须失败而不是伪成功():
    worker = SyncOrchestrator(_Database())

    with pytest.raises(ValueError, match="docId"):
        await worker.run_sync({
            "task_code": "SYNC-invalid",
            "payload": {"sourceType": "feishu", "sourceConfig": {"credentialCipher": "v1.invalid.invalid"}},
        })
