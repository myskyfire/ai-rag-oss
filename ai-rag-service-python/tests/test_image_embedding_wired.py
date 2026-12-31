"""KB 级图片向量化接线测试：payload.multimodalEmbeddingConfig → runtime_config。"""

import pytest

from app.core.config import load_settings
from app.worker.ingest.ingest_dispatcher import IngestDispatcher


def _dispatcher() -> IngestDispatcher:
    dispatcher = IngestDispatcher.__new__(IngestDispatcher)
    dispatcher._settings = load_settings()
    return dispatcher


@pytest.mark.parametrize(
    "payload,expected",
    [
        (
            {"multimodalEmbeddingConfig": {"enabled": False, "model": "mm-v1", "apiUrl": "https://x", "apiKey": "k"}},
            (None, None, None),
        ),
        (
            {"multimodalEmbeddingConfig": {"enabled": True}},
            (None, None, None),
        ),
        (
            {
                "multimodalEmbeddingConfig": {
                    "enabled": True,
                    "model": "mm-kb",
                    "apiUrl": "https://kb.invalid/v1",
                    "apiKey": "kb-only-key",
                },
                "configSnapshot": {
                    "multimodalEmbeddingModel": "stale-model",
                    "multimodalEmbeddingApiUrl": "https://stale.invalid/v1",
                },
            },
            ("mm-kb", "https://kb.invalid/v1", "kb-only-key"),
        ),
        (
            {
                "multimodalEmbeddingConfig": {"enabled": False},
                "configSnapshot": {"multimodalEmbeddingModel": "stale-model"},
            },
            (None, None, None),
        ),
    ],
)
def test_resolve_runtime_config_multimodal_embedding(payload, expected):
    """payload 配置优先且显式关闭时不被快照/全局 env 回退误启用。"""
    cfg = _dispatcher()._resolve_runtime_config(payload)
    actual = (
        cfg.multimodal_embedding_model,
        cfg.multimodal_embedding_api_url,
        cfg.multimodal_embedding_api_key,
    )
    assert actual == expected
