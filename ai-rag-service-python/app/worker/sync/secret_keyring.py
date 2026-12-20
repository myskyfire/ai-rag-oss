"""Cross-language secret key ring resolver.

Mirrors the Java ``SecretKeyRing`` / ``LocalSecretKeyProvider`` / ``VaultSecretKeyProvider``
so that credential envelopes written by the Java control plane can be decrypted here.

The ring is shared via the ``RAG_SECRET_KEYRING`` environment variable::

    {"active":"k2026q1","keys":{"k2026q1":"<base64 32B>","k2025q4":"<base64 32B>"}}

For the local backend a material is either a base64-encoded 32-byte key (used as-is)
or a passphrase (SHA-256 derived), identical to Java's LocalSecretKeyProvider.
For the vault backend (``RAG_SECRETS_KMS=vault``) a material is a secret path under
``RAG_SECRETS_VAULT_PATH_PREFIX`` and the real key is fetched from Vault KV v2.
"""

from __future__ import annotations

import base64
import hashlib
import json
import os
import urllib.request

RING_ENV = "RAG_SECRET_KEYRING"


class SecretKeyRingError(ValueError):
    """Key ring is missing, malformed, or does not contain the requested key."""


def load_ring() -> tuple[str | None, dict[str, str]]:
    """Return (activeKeyId, {keyId: material}) from the shared env, or (None, {})."""
    raw = os.environ.get(RING_ENV, "")
    if not raw or not raw.strip():
        return None, {}
    try:
        root = json.loads(raw)
        if not isinstance(root, dict):
            raise ValueError("ring must be a JSON object")
        keys = root.get("keys", {})
        if not isinstance(keys, dict):
            raise ValueError("keys must be a JSON object")
        active = root.get("active")
        return active, {str(k): str(v) for k, v in keys.items()}
    except (ValueError, TypeError) as exc:
        raise SecretKeyRingError("malformed RAG_SECRET_KEYRING") from exc


def resolve_key(key_id: str, material: str | None = None) -> bytes:
    """Resolve a keyId to a 32-byte AES key using the configured backend."""
    if not key_id:
        raise SecretKeyRingError("empty keyId")
    if material is None:
        _, keys = load_ring()
        material = keys.get(key_id)
    if not material:
        raise SecretKeyRingError(f"unknown keyId: {key_id}")
    if os.getenv("RAG_SECRETS_KMS", "local").strip().lower() == "vault":
        return _resolve_vault(key_id, material)
    return _resolve_local(material)


def _resolve_local(material: str) -> bytes:
    """Base64 32-byte key if valid, otherwise SHA-256 of the UTF-8 passphrase."""
    try:
        raw = base64.b64decode(material.strip(), validate=True)
        if len(raw) == 32:
            return raw
    except (ValueError, TypeError):
        pass
    return hashlib.sha256(material.encode("utf-8")).digest()


def _resolve_vault(key_id: str, path: str) -> bytes:
    """Fetch the secret material from Vault KV v2 and resolve it locally."""
    address = os.getenv("VAULT_ADDR", "http://127.0.0.1:8200").rstrip("/")
    mount = os.getenv("RAG_SECRETS_VAULT_MOUNT", "secret").strip("/")
    prefix = os.getenv("RAG_SECRETS_VAULT_PATH_PREFIX", "rag/secrets").strip("/")
    field = os.getenv("RAG_SECRETS_VAULT_FIELD", "key")
    token = os.getenv("VAULT_TOKEN", "")
    url = f"{address}/v1/{mount}/data/{prefix}/{path.strip('/')}"
    headers = {"Accept": "application/json"}
    if token:
        headers["X-Vault-Token"] = token
    try:
        request = urllib.request.Request(url, headers=headers)
        with urllib.request.urlopen(request, timeout=3) as response:
            body = json.load(response)
        data = body["data"]["data"]
        if not isinstance(data, dict):
            raise ValueError("data.data is not an object")
        material = data.get(field)
        if not material:
            material = next(iter(data.values()))
        return _resolve_local(str(material))
    except Exception as exc:
        raise SecretKeyRingError(
            f"failed to load keyId {key_id} from Vault: {exc}"
        ) from exc
