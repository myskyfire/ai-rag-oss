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


def _v2_credential_cipher(key: bytes, key_id: str, credentials: dict[str, str]) -> str:
    nonce = bytes(range(12))
    ciphertext = AESGCM(key).encrypt(
        nonce, json.dumps(credentials, separators=(",", ":")).encode("utf-8"), None
    )
    return "v2.{}.{}.{}".format(
        key_id,
        base64.urlsafe_b64encode(nonce).rstrip(b"=").decode(),
        base64.urlsafe_b64encode(ciphertext).rstrip(b"=").decode(),
    )


def test_v2信封凭据可按keyId解密(monkeypatch: pytest.MonkeyPatch):
    old_key = bytes(range(32))
    new_key = bytes(range(32, 64))
    monkeypatch.setenv("RAG_SECRETS_KMS", "local")
    monkeypatch.setenv(
        "RAG_SECRET_KEYRING",
        json.dumps({
            "active": "kNew",
            "keys": {
                "kOld": base64.b64encode(old_key).decode(),
                "kNew": base64.b64encode(new_key).decode(),
            },
        }),
    )

    old_cipher = _v2_credential_cipher(old_key, "kOld", {"appId": "cli_old", "appSecret": "s1"})
    new_cipher = _v2_credential_cipher(new_key, "kNew", {"appId": "cli_new", "appSecret": "s2"})

    assert decrypt_credential_cipher(old_cipher) == {"appId": "cli_old", "appSecret": "s1"}
    assert decrypt_credential_cipher(new_cipher) == {"appId": "cli_new", "appSecret": "s2"}


def test_v1凭据在密钥环启用后仍可解密(monkeypatch: pytest.MonkeyPatch):
    key = bytes(range(32))
    monkeypatch.setenv("RAG_DATASOURCE_CRYPTO_KEY", base64.b64encode(key).decode())
    monkeypatch.setenv("RAG_SECRET_KEYRING", json.dumps({"active": "kNew", "keys": {"kNew": "x"}}))

    assert decrypt_credential_cipher(
        _credential_cipher(key, {"appId": "cli_v1", "appSecret": "s3"})
    ) == {"appId": "cli_v1", "appSecret": "s3"}


def test_v2未知keyId被拒绝(monkeypatch: pytest.MonkeyPatch):
    key = bytes(range(32))
    monkeypatch.setenv("RAG_SECRETS_KMS", "local")
    monkeypatch.setenv(
        "RAG_SECRET_KEYRING",
        json.dumps({"active": "kNew", "keys": {"kNew": base64.b64encode(key).decode()}}),
    )
    cipher = _v2_credential_cipher(key, "kUnknown", {"appId": "x", "appSecret": "y"})

    with pytest.raises(DataSourceCredentialError, match="unavailable or invalid"):
        decrypt_credential_cipher(cipher)
