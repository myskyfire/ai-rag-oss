"""音视频 ASR 客户端（可运行骨架 + 可降级）。

设计依据：《RAG文档理解增强（ASR与可插拔解析引擎路由）实施方案》——
ASR 以独立 HTTP 服务提供，Python 侧只做客户端；走 OpenAI whisper 兼容的
`/audio/transcriptions` 接口，对接 whisper.cpp / faster-whisper server / 云端兼容网关均可。

启用条件：仅知识库页面「音频转写」开关 + ASR 模型（模型/端点/密钥由 Java 从 kb_model 解析后
经任务 payload.asrConfig 下发）。不再读取 ENABLE_ASR / ASR_API_URL / ASR_MODEL / ASR_API_KEY 等环境变量。
默认关闭；未配置时 AudioAsrParser 返回明确的"未启用"提示，不崩溃、不误当文本处理。
"""

from __future__ import annotations

import logging

logger = logging.getLogger(__name__)


class AsrUnavailableError(RuntimeError):
    """ASR 服务未配置或不可用——调用方据此给出明确提示，不伪装成解析成功。"""


class AsrClient:
    """OpenAI whisper 兼容的 ASR HTTP 客户端。"""

    def __init__(self, api_url: str | None, api_key: str | None = None,
                 model: str | None = "whisper-1", timeout: float = 120.0) -> None:
        self.api_url = (api_url or "").rstrip("/")
        self.api_key = api_key
        self.model = model or "whisper-1"
        self.timeout = timeout

    @property
    def enabled(self) -> bool:
        return bool(self.api_url)

    async def transcribe(self, raw_bytes: bytes, filename: str = "") -> str:
        """把音频字节转写为文本。

        Raises:
            AsrUnavailableError: 服务未配置、不可达、超时或返回格式异常。
        """
        if not self.enabled:
            raise AsrUnavailableError("ASR API 地址未配置")

        try:
            import httpx

            headers: dict[str, str] = {}
            if self.api_key:
                headers["Authorization"] = f"Bearer {self.api_key}"

            # OpenAI 兼容：POST /audio/transcriptions，multipart file + model。
            # 兼容用户填根路径、/v1 或完整 /v1/audio/transcriptions 端点。
            endpoint = self.api_url
            if not endpoint.endswith("/audio/transcriptions"):
                if not endpoint.endswith("/v1"):
                    endpoint = endpoint + "/v1"
                endpoint = endpoint + "/audio/transcriptions"
            async with httpx.AsyncClient(timeout=self.timeout) as client:
                resp = await client.post(
                    endpoint,
                    files={"file": (filename or "audio.mp3", raw_bytes)},
                    data={"model": self.model},
                    headers=headers,
                )
                resp.raise_for_status()
                payload = resp.json()
            text = payload.get("text") if isinstance(payload, dict) else None
            if not isinstance(text, str) or not text.strip():
                raise AsrUnavailableError("ASR 返回空文本")
            logger.info("【ASR】转写成功 | 文件=%s | 字符=%d", filename, len(text))
            return text.strip()
        except AsrUnavailableError:
            raise
        except Exception as exc:  # noqa: BLE001 - 统一包装为可降级的 ASR 异常
            raise AsrUnavailableError(f"ASR 调用失败: {exc}") from exc
