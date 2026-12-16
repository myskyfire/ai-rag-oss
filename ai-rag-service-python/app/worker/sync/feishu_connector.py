"""飞书数据源连接器。

从飞书文档、知识库拉取内容，转换为统一的 SyncItem 格式交给入库流水线。

设计依据：
- RAG数据同步设计文档（飞书-Jira-外部系统）.md
- 飞书开放平台：https://open.feishu.cn/document

凭证来源（优先级）：
1. data_source 的 configJson.sourceConfig.appId/appSecret（任务级覆盖）
2. 环境变量 FEISHU_APP_ID / FEISHU_APP_SECRET（全局默认）
"""

import json
import logging
import os
from dataclasses import dataclass, field
from typing import Any

logger = logging.getLogger(__name__)

# 飞书 API 基础路径（优先用环境变量，兜底默认值）
FEISHU_BASE_URL = os.getenv("FEISHU_BASE_URL", "https://open.feishu.cn/open-apis")


@dataclass
class FeishuDocContent:
    """飞书文档解析结果。"""
    title: str
    body: str           # Markdown 纯文本
    blocks: list[dict]  # 原始 block 列表


@dataclass
class SyncItem:
    """统一同步数据格式，对齐 kb_item 表字段。"""
    kb_id: int
    source_type: str = "feishu"
    source_ref: str = ""
    source_url: str = ""
    item_title: str = ""
    content_text: str = ""
    knowledge_type: str = "document"
    parse_mode: str = "text"
    ext_attrs: dict = field(default_factory=dict)


class FeishuConnector:
    """飞书连接器：认证 + 文档拉取 + 格式转换。"""

    def __init__(self, app_id: str = "", app_secret: str = "") -> None:
        self._app_id = app_id
        self._app_secret = app_secret
        self._token: str | None = None

    @property
    def enabled(self) -> bool:
        return bool(self._app_id and self._app_secret)

    # ── 认证 ──────────────────────────────────────────

    async def _get_token(self) -> str:
        if self._token:
            return self._token
        import aiohttp
        url = f"{FEISHU_BASE_URL}/auth/v3/tenant_access_token/internal"
        body = {"app_id": self._app_id, "app_secret": self._app_secret}
        async with aiohttp.ClientSession() as session:
            async with session.post(url, json=body) as resp:
                data = await resp.json()
                if data.get("code") != 0:
                    raise RuntimeError("飞书 token 获取失败")
                self._token = data["tenant_access_token"]
                logger.info("飞书 tenant_access_token 获取成功")
        return self._token

    # ── 文档内容拉取 ──────────────────────────────────

    async def fetch_doc(self, doc_token: str) -> FeishuDocContent:
        """拉取飞书文档完整内容（Markdown 格式）。"""
        logger.info("【飞书】文档拉取开始")
        token = await self._get_token()
        assert token is not None
        import aiohttp

        # 获取文档基本信息
        meta_url = f"{FEISHU_BASE_URL}/docx/v1/documents/{doc_token}"
        async with aiohttp.ClientSession() as session:
            async with session.get(
                meta_url,
                headers={"Authorization": f"Bearer {token}"},
            ) as resp:
                meta = await resp.json()
                if meta.get("code") != 0:
                    raise RuntimeError("飞书文档元数据获取失败")
                title = meta.get("data", {}).get("document", {}).get("title", doc_token)

        # 获取文档 block 列表
        blocks_url = f"{FEISHU_BASE_URL}/docx/v1/documents/{doc_token}/blocks"
        all_blocks: list[dict] = []
        page_token: str | None = None
        async with aiohttp.ClientSession() as session:
            while True:
                params = {"page_size": 500}
                if page_token:
                    params["page_token"] = page_token
                async with session.get(
                    blocks_url,
                    headers={"Authorization": f"Bearer {token}"},
                    params=params,
                ) as resp:
                    data = await resp.json()
                    if data.get("code") != 0:
                        raise RuntimeError("飞书文档 block 拉取失败")
                    block_data = data.get("data", {})
                    items = block_data.get("items", [])
                    all_blocks.extend(items)
                    if not block_data.get("has_more"):
                        break
                    page_token = block_data.get("page_token")

        # 提取纯文本
        body = self._blocks_to_text(all_blocks)

        logger.info(
            "【飞书】文档拉取完成 | blocks=%d | body_len=%d",
            len(all_blocks), len(body),
        )
        return FeishuDocContent(title=title, body=body, blocks=all_blocks)

    def _blocks_to_text(self, blocks: list[dict]) -> str:
        """递归提取 block 树中的文本内容。"""
        parts: list[str] = []

        for block in blocks:
            block_type = block.get("block_type", 0)
            text_elements = block.get("text", {}).get("elements", [])

            # 提取文本
            line_parts: list[str] = []
            for el in text_elements:
                if el.get("text_run"):
                    line_parts.append(el["text_run"].get("content", ""))

            line = "".join(line_parts)

            # 标题加前缀
            if block_type == 2:  # 一级标题
                parts.append(f"# {line}")
            elif block_type == 3:  # 二级标题
                parts.append(f"## {line}")
            elif block_type == 4:
                parts.append(f"### {line}")
            elif line.strip():
                parts.append(line)

            # 递归子 block
            children = block.get("children", [])
            if children:
                parts.append(self._blocks_to_text(children))

        return "\n\n".join(parts)

    # ── 转换为 SyncItem ───────────────────────────────

    def to_sync_items(
        self,
        doc: FeishuDocContent,
        kb_id: int,
        source_ref: str,
        source_url: str = "",
    ) -> list[SyncItem]:
        """将飞书文档转换为统一的 SyncItem 格式。"""
        item = SyncItem(
            kb_id=kb_id,
            source_type="feishu",
            source_ref=source_ref,
            source_url=source_url or f"https://{os.getenv('FEISHU_DOMAIN','feishu.cn')}/docx/{source_ref}",
            item_title=doc.title,
            content_text=doc.body,
            knowledge_type="document",
            parse_mode="text",
            ext_attrs={"source": "feishu", "doc_token": source_ref},
        )
        return [item]
