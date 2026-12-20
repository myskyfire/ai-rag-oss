"""Tests for the cross-language secret key ring resolver."""

import base64
import hashlib
import json

import pytest

from app.worker.sync.secret_keyring import (
    SecretKeyRingError,
    load_ring,
    resolve_key,
)


def test_local_base64_key_used_as_is(monkeypatch: pytest.MonkeyPatch):
    key = bytes(range(32))
    monkeypatch.setenv("RAG_SECRETS_KMS", "local")
    monkeypatch.setenv(
        "RAG_SECRET_KEYRING",
        json.dumps({"active": "k1", "keys": {"k1": base64.b64encode(key).decode()}}),
    )

    assert resolve_key("k1") == key


def test_local_passphrase_sha256_derived(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setenv("RAG_SECRETS_KMS", "local")
    monkeypatch.setenv(
        "RAG_SECRET_KEYRING",
        json.dumps({"active": "k1", "keys": {"k1": "my-passphrase"}}),
    )

    assert resolve_key("k1") == hashlib.sha256(b"my-passphrase").digest()


def test_unknown_key_id_rejected(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setenv("RAG_SECRETS_KMS", "local")
    monkeypatch.setenv(
        "RAG_SECRET_KEYRING",
        json.dumps({"active": "k1", "keys": {"k1": "pass"}}),
    )

    with pytest.raises(SecretKeyRingError, match="unknown keyId"):
        resolve_key("kMissing")


def test_empty_ring(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.delenv("RAG_SECRET_KEYRING", raising=False)
    assert load_ring() == (None, {})


def test_vault_path_resolved_via_kv_v2(monkeypatch: pytest.MonkeyPatch):
    key = bytes(range(32, 64))
    captured: dict[str, object] = {}

    class _Response:
        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def read(self):
            return json.dumps({
                "data": {"data": {"key": base64.b64encode(key).decode()}}
            }).encode()

    def fake_urlopen(request, timeout):
        captured["url"] = request.full_url
        captured["token"] = request.headers.get("X-vault-token")
        return _Response()

    monkeypatch.setenv("RAG_SECRETS_KMS", "vault")
    monkeypatch.setenv("VAULT_ADDR", "http://vault:8200/")
    monkeypatch.setenv("VAULT_TOKEN", "hvs.testtoken")
    monkeypatch.setenv("RAG_SECRETS_VAULT_MOUNT", "secret")
    monkeypatch.setenv("RAG_SECRETS_VAULT_PATH_PREFIX", "rag/keys")
    monkeypatch.setattr("urllib.request.urlopen", fake_urlopen)

    assert resolve_key("k1", "k1") == key
    assert captured["url"] == "http://vault:8200/v1/secret/data/rag/keys/k1"
    assert captured["token"] == "hvs.testtoken"
