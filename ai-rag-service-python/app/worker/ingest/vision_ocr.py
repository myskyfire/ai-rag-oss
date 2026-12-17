"""多模态视觉模型调用工具（OCR / 图片描述共用）。

设计依据：
- 实测验证：qwen3-omni-flash（OpenAI 兼容端点）可对扫描页图片做 OCR，
  约 4.8s/页。配置来自 Java 模型管理页解析后的明文，经任务 payload 注入。
- fail-soft：任何调用失败都返回 None，由调用方降级，绝不阻断入库。
"""

from __future__ import annotations

import base64
import logging
from typing import Any

logger = logging.getLogger(__name__)

# 扫描页 OCR 专用 prompt（系统私有，业务自定义指令不得拼接进来）。
# 借鉴 WeKnora image_multimodal.go 的 scanned_pdf prompt：保留段落层级、
# 表格用 Markdown、公式用 LaTeX、忽略页眉页脚页码，并约定"无文字"固定回复，
# 便于下游把"没有文字"与"OCR 失败"区分开。
OCR_PROMPT = (
    "你是一个 OCR 与文档版面提取助手。输入图片是一份扫描文档的一页。\n"
    "请仔细提取图中所有文字与版面结构，用纯 Markdown 输出，并要求：\n"
    "1. 忽略页眉、页脚和页码。\n"
    "2. 尽量保留原文的段落与标题层级结构。\n"
    "3. 表格用 Markdown 表格语法表示。\n"
    "4. 数学公式用 $ 或 $$ 包裹的 LaTeX 表示。\n"
    "5. 只输出提取到的文字内容，不要输出 HTML 标签、推理过程或任何额外评论。\n"
    "6. 如果图中确实没有任何可识别的文字，只回复：No text content."
)

# WeKnora ocr_sanitizer.go 的"无文字"契约：模型可能用多种写法表达同一件事，
# 统一归一为空，避免把"没有文字"这类说明当正文入库。
_NO_TEXT_PATTERNS = (
    "no text content",
    "no recognizable text",
    "无文字内容",
    "没有文字",
    "未识别到文字",
    "无文字",
)


def normalize_vision_text(text: str | None) -> str | None:
    """把'无文字'类回复归一为 None；其余原样返回（去首尾空白）。"""
    if text is None:
        return None
    stripped = text.strip()
    if not stripped:
        return None
    # 去掉可能包裹的 markdown code fence / 简单 HTML 标签再比对
    probe = stripped
    for fence in ("```markdown", "```md", "```html", "```text", "```"):
        probe = probe.replace(fence, "")
    probe = probe.replace("<p>", "").replace("</p>", "")
    probe = probe.strip().lower().rstrip(".。!！")
    if probe in _NO_TEXT_PATTERNS:
        return None
    return stripped

DESCRIBE_PROMPT = (
    "请描述这张图片的内容。如果是文档截图，请描述文档的结构和主要信息；"
    "如果是图表，请描述图表类型和数据趋势；如果是自然图片，请描述场景和主要元素。"
    "请用中文回答，控制在 200 字以内。"
)

_EXT_TO_MIME = {
    "png": "image/png", "jpg": "image/jpeg", "jpeg": "image/jpeg",
    "tiff": "image/tiff", "tif": "image/tiff", "bmp": "image/bmp",
    "webp": "image/webp",
}


def normalize_chat_url(api_url: str) -> str:
    """把 base url / 带 /v1 / 已含完整端点 三种配置统一成 chat/completions。"""
    url = api_url.rstrip("/")
    if not url.endswith("/chat/completions"):
        if not url.endswith("/v1"):
            url += "/v1"
        url += "/chat/completions"
    return url


def resolve_vision_config(
    task_cfg: dict | None,
    base_config: Any,
) -> dict:
    """合并任务级覆盖与全局配置，任务级优先。

    返回 {enabled, model, api_url, api_key, timeout}。
    """
    task_cfg = task_cfg or {}
    def pick(key: str, global_name: str, default: Any = None) -> Any:
        if key in task_cfg:
            return task_cfg.get(key)
        return getattr(base_config, global_name, default) if base_config is not None else default

    # 兼容全局配置里的 camelCase（任务 payload）与 snake_case（AppSettings）
    enabled = pick("enabled", "enable_multimodal", False)
    model = pick("model", "multimodal_model", None) or pick("model", "model", None)
    api_url = pick("apiUrl", "multimodal_api_url", None) or pick("api_url", "multimodal_api_url", None)
    api_key = pick("apiKey", "multimodal_api_key", None) or pick("api_key", "multimodal_api_key", None)
    timeout = pick("multimodal_timeout", "multimodal_timeout", 30.0)
    return {
        "enabled": bool(enabled),
        "model": model,
        "api_url": api_url,
        "api_key": api_key,
        "timeout": timeout,
    }


async def call_vision(
    image_bytes: bytes,
    filename: str,
    *,
    api_url: str,
    model: str,
    api_key: str | None = None,
    timeout: float = 30.0,
    prompt: str = OCR_PROMPT,
    max_tokens: int = 1024,
    normalize_no_text: bool = True,
) -> str | None:
    """调用多模态视觉模型，返回文本结果；失败返回 None（fail-soft）。

    normalize_no_text=True（默认）：把"No text content/无文字内容"等回复归一为
    None，让调用方走空正文/占位符链路，而不是把"没有文字"写进知识库。
    """
    import httpx

    if not api_url or not model:
        return None

    ext = filename.rsplit(".", 1)[-1].lower() if "." in filename else "png"
    mime = _EXT_TO_MIME.get(ext, "image/png")
    data_url = f"data:{mime};base64,{base64.b64encode(image_bytes).decode('ascii')}"
    body = {
        "model": model,
        "messages": [{
            "role": "user",
            "content": [
                {"type": "image_url", "image_url": {"url": data_url}},
                {"type": "text", "text": prompt},
            ],
        }],
        "max_tokens": max_tokens,
    }
    headers = {"Content-Type": "application/json"}
    if api_key:
        headers["Authorization"] = f"Bearer {api_key}"

    try:
        async with httpx.AsyncClient(timeout=timeout) as client:
            resp = await client.post(normalize_chat_url(api_url), json=body, headers=headers)
            resp.raise_for_status()
            data = resp.json()
        choices = data.get("choices") or []
        if choices:
            content = (choices[0].get("message") or {}).get("content")
            result = normalize_vision_text(content) if normalize_no_text else (
                str(content).strip() if content else None
            )
            if result:
                logger.info("视觉模型返回文本 | 文件=%s | 长度=%d", filename, len(result))
                return result
            if content and str(content).strip():
                logger.info("视觉模型回复'无文字'，归一为空 | 文件=%s", filename)
                return None
        logger.warning("视觉模型返回空内容 | 文件=%s", filename)
    except Exception as exc:  # noqa: BLE001 - fail-soft
        logger.warning("视觉模型调用失败，降级 | 文件=%s | 原因=%s", filename, exc)
    return None
