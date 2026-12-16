"""Decrypt datasource credential envelopes produced by the Java control plane."""

import base64
import json
import os

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM


class DataSourceCredentialError(ValueError):
    """Datasource configuration cannot be used safely."""


def decrypt_credential_cipher(
    value: str,
    required_fields: tuple[str, ...] = ("appId", "appSecret"),
    label: str = "Feishu",
) -> dict[str, str]:
    """解密 Java 控制面写入的凭据信封。

    飞书信封包含 appId/appSecret；Confluence 信封仅包含 token。调用方通过
    ``required_fields`` 声明自己需要的字段，避免把一种连接器的字段结构写死在公共层。
    """
    if not value or not isinstance(value, str):
        raise DataSourceCredentialError(f"{label} credentials are not configured")
    try:
        version, nonce_b64, ciphertext_b64 = value.split(".")
        if version != "v1":
            raise ValueError("unsupported envelope version")
        key = base64.b64decode(os.environ["RAG_DATASOURCE_CRYPTO_KEY"], validate=True)
        if len(key) != 32:
            raise ValueError("invalid key length")
        padded = lambda item: item + "=" * (-len(item) % 4)
        plaintext = AESGCM(key).decrypt(
            base64.urlsafe_b64decode(padded(nonce_b64)),
            base64.urlsafe_b64decode(padded(ciphertext_b64)),
            None,
        )
        credentials = json.loads(plaintext.decode("utf-8"))
        if not isinstance(credentials, dict):
            raise ValueError("credential envelope must be an object")
        if any(not credentials.get(field) for field in required_fields):
            raise ValueError("missing credential fields")
        return {key: value for key, value in credentials.items() if isinstance(value, str)}
    except (KeyError, ValueError, UnicodeDecodeError, json.JSONDecodeError, InvalidTag) as exc:
        raise DataSourceCredentialError(f"{label} credentials are unavailable or invalid") from exc
