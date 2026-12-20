"""Decrypt datasource credential envelopes produced by the Java control plane.

Envelope formats:
  v1.<nonce>.<cipher>            legacy single key from RAG_DATASOURCE_CRYPTO_KEY
  v2.<keyId>.<nonce>.<cipher>    key rotation; keyId resolved from RAG_SECRET_KEYRING
"""

import base64
import json
import os

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

from app.worker.sync.secret_keyring import SecretKeyRingError, resolve_key


class DataSourceCredentialError(ValueError):
    """Datasource configuration cannot be used safely."""


def _legacy_key() -> bytes:
    key = base64.b64decode(os.environ["RAG_DATASOURCE_CRYPTO_KEY"], validate=True)
    if len(key) != 32:
        raise ValueError("invalid legacy key length")
    return key


def _b64url_decode(item: str) -> bytes:
    padded = item + "=" * (-len(item) % 4)
    return base64.urlsafe_b64decode(padded)


def decrypt_credential_cipher(
    value: str,
    required_fields: tuple[str, ...] = ("appId", "appSecret"),
    label: str = "Feishu",
) -> dict[str, str]:
    """解密 Java 控制面写入的凭据信封。

    飞书信封包含 appId/appSecret；Confluence 信封仅包含 token。调用方通过
    ``required_fields`` 声明自己需要的字段，避免把一种连接器的字段结构写死在公共层。
    v1 用传统单密钥；v2 按信封里的 keyId 从共享密钥环取密钥，支撑平滑轮换。
    """
    if not value or not isinstance(value, str):
        raise DataSourceCredentialError(f"{label} credentials are not configured")
    try:
        parts = value.split(".")
        version = parts[0]
        if version == "v1" and len(parts) == 3:
            key = _legacy_key()
            nonce_b64, ciphertext_b64 = parts[1], parts[2]
        elif version == "v2" and len(parts) == 4:
            key = resolve_key(parts[1])
            nonce_b64, ciphertext_b64 = parts[2], parts[3]
        else:
            raise ValueError("unsupported credential envelope version")
        plaintext = AESGCM(key).decrypt(
            _b64url_decode(nonce_b64),
            _b64url_decode(ciphertext_b64),
            None,
        )
        credentials = json.loads(plaintext.decode("utf-8"))
        if not isinstance(credentials, dict):
            raise ValueError("credential envelope must be an object")
        if any(not credentials.get(field) for field in required_fields):
            raise ValueError("missing credential fields")
        return {k: v for k, v in credentials.items() if isinstance(v, str)}
    except (KeyError, ValueError, UnicodeDecodeError, json.JSONDecodeError,
            InvalidTag, SecretKeyRingError) as exc:
        raise DataSourceCredentialError(f"{label} credentials are unavailable or invalid") from exc
