"""
GraphRAG 知识图谱实体与关系提取 Worker。

设计依据：
- RAG能力矩阵与分期落地清单.md §22 Graph RAG
- 实体类型与关系类型由知识库 graphConfig 配置驱动，未配置时使用默认代码基础设施类型
- 使用 LLM (Chat Completions) 从文档分块中提取结构化实体和关系
"""

import json
import logging
import re

logger = logging.getLogger(__name__)

# ── 默认实体/关系定义（仅当 graphConfig 未提供时使用，兼容已有知识库）─────────

_DEFAULT_ENTITY_TYPES = [
    {"type": "Service", "description": '微服务名称（如"订单服务"、"用户中心"、"payment-service"）', "displayName": "微服务"},
    {"type": "API", "description": 'API 接口（如"GET /api/orders"、"createOrder"、"查询用户接口"）', "displayName": "API接口"},
    {"type": "Database", "description": '数据库/存储系统（如"MySQL-OrderDB"、Redis、Elasticsearch）', "displayName": "数据库"},
    {"type": "Middleware", "description": '中间件（如"Kafka"、"RabbitMQ"、"Nginx"、"Gateway"）', "displayName": "中间件"},
    {"type": "ConfigItem", "description": '配置项/参数（如"spring.datasource.url"、"maxRetryTimes"）', "displayName": "配置项"},
    {"type": "Product", "description": '产品/系统（如"RAG平台"、"ECP系统"、"用户中心"）', "displayName": "产品"},
    {"type": "Feature", "description": '功能模块（如"订单查询"、"用户登录"、"数据导出"）', "displayName": "功能模块"},
    {"type": "Version", "description": '版本号（如"v2.1.0"、"3.0"）', "displayName": "版本"},
    {"type": "Pipeline", "description": '数据管道/流（如"数据清洗管道"、"ETL任务"、"消息处理流"）', "displayName": "数据管道"},
    {"type": "UpstreamSystem", "description": '上游系统（如"企业微信"、"SSO系统"、"CRM"）', "displayName": "上游系统"},
    {"type": "DownstreamSystem", "description": '下游系统（如"数据仓库"、"BI报表"、"告警系统"）', "displayName": "下游系统"},
]

_DEFAULT_RELATION_TYPES = [
    {"relation": "CALLS", "description": "A 调用 B 的接口", "sourceTypes": None, "targetTypes": None},
    {"relation": "DEPENDS_ON", "description": "A 依赖 B 才能正常运行", "sourceTypes": None, "targetTypes": None},
    {"relation": "CONTAINS", "description": "A 包含 B 作为其一部分", "sourceTypes": None, "targetTypes": None},
    {"relation": "UPSTREAM_OF", "description": "A 是 B 的上游（数据/消息从 A 流向 B）", "sourceTypes": None, "targetTypes": None},
    {"relation": "DOWNSTREAM_OF", "description": "A 是 B 的下游（数据/消息从 B 流向 A）", "sourceTypes": None, "targetTypes": None},
    {"relation": "ASSOCIATED_WITH", "description": "A 和 B 存在一般关联", "sourceTypes": None, "targetTypes": None},
    {"relation": "BELONGS_TO", "description": "A 属于 B（如 API 属于 Service）", "sourceTypes": None, "targetTypes": None},
]

# ── 向后兼容别名（旧代码引用的常量）───────────────────────────────────────────

ENTITY_TYPES = [et["type"] for et in _DEFAULT_ENTITY_TYPES]
RELATION_TYPES = [rt["relation"] for rt in _DEFAULT_RELATION_TYPES]


def _build_system_prompt(entity_types: list[dict], relation_types: list[dict], extra: str = "") -> str:
    """根据配置动态生成 LLM 提取 System Prompt。"""

    entity_lines: list[str] = []
    for et in entity_types:
        t = et["type"]
        desc = et.get("description", t)
        display = et.get("displayName", t)
        entity_lines.append(f"- {t}: {display}（{desc}）" if display != t else f"- {t}: {desc}")

    relation_lines: list[str] = []
    for rt in relation_types:
        r = rt["relation"]
        desc = rt.get("description", r)
        source = rt.get("sourceTypes")
        target = rt.get("targetTypes")
        if source and target:
            relation_lines.append(
                f"- {r}: {desc}（源端类型={source}，目标端类型={target}）"
            )
        elif source:
            relation_lines.append(f"- {r}: {desc}（源端类型={source}）")
        elif target:
            relation_lines.append(f"- {r}: {desc}（目标端类型={target}）")
        else:
            relation_lines.append(f"- {r}: {desc}")

    prompt = f"""你是一个知识图谱实体关系提取专家。你需要从给定的文档文本中提取实体和关系。

实体类型（只能从以下中选择）：
{chr(10).join(entity_lines)}

关系类型（只能从以下中选择）：
{chr(10).join(relation_lines)}"""

    if extra:
        prompt += f"\n\n额外要求：{extra}"

    prompt += """

要求：
1. 只提取文中明确出现的实体，不要推测
2. 每个实体必须有 name（简短标识名）、type（从上述类型中选择）、description（一句话描述）
3. 每条关系必须有 from_name、from_type、to_name、to_type、relation（关系类型）、evidence（原文证据片段）、confidence（0.0-1.0 置信度）
4. 输出必须是合法 JSON，格式如下：
{
  "entities": [
    {"name": "实体名", "type": "实体类型", "description": "简短描述"}
  ],
  "relations": [
    {"from_name": "A", "from_type": "类型", "to_name": "B", "to_type": "类型", "relation": "关系类型", "evidence": "原文证据", "confidence": 0.9}
  ]
}
5. 不要输出 JSON 之外的任何内容，不要用 markdown 代码块包裹"""
    return prompt


# ── 预构建默认 System Prompt（兼容未配置 graphConfig 的知识库）────────────────

_DEFAULT_SYSTEM_PROMPT = _build_system_prompt(_DEFAULT_ENTITY_TYPES, _DEFAULT_RELATION_TYPES)


class GraphExtractWorker:
    """知识图谱实体/关系提取 Worker。

    使用 LLM 从文档分块文本中提取结构化实体和关系，
    输出可直接写入 Neo4j 的数据结构。

    实体/关系类型由知识库 ext_attrs.graphConfig 配置驱动，
    未配置时使用默认代码基础设施领域类型。
    """

    def __init__(
        self,
        llm_api_url: str,
        llm_model: str,
        llm_api_key: str = "",
        llm_timeout_ms: int = 300000,
        graph_config: dict | None = None,
    ) -> None:
        self._api_url = (
            llm_api_url.rstrip("/") + "/v1/chat/completions"
            if llm_api_url and "/v1" not in llm_api_url
            else llm_api_url
        )
        self._model = llm_model
        self._api_key = llm_api_key
        # 知识图谱提取 prompt + 输出都很大，强制最小 300 秒超时
        self._timeout_ms = max(llm_timeout_ms, 300000)

        # ── 解析 graphConfig：实体/关系类型 + 校验集 ──
        if graph_config and graph_config.get("entityTypes"):
            entity_types = graph_config["entityTypes"]
            logger.info(
                "【GraphRAG】使用知识库自定义实体类型 | types=%s",
                [et["type"] for et in entity_types],
            )
        else:
            entity_types = _DEFAULT_ENTITY_TYPES
            logger.info("【GraphRAG】使用默认实体类型 | types=%s", ENTITY_TYPES)

        if graph_config and graph_config.get("relationTypes"):
            relation_types = graph_config["relationTypes"]
            logger.info(
                "【GraphRAG】使用知识库自定义关系类型 | relations=%s",
                [rt["relation"] for rt in relation_types],
            )
        else:
            relation_types = _DEFAULT_RELATION_TYPES
            logger.info("【GraphRAG】使用默认关系类型 | relations=%s", RELATION_TYPES)

        extra_prompt = (graph_config or {}).get("extractionPromptExtra", "")

        # 内置类型集合（用于校验 LLM 提取结果）
        self._entity_type_set: set[str] = {et["type"] for et in entity_types}
        self._relation_type_set: set[str] = {rt["relation"] for rt in relation_types}

        # 动态生成 System Prompt
        self._system_prompt = _build_system_prompt(entity_types, relation_types, extra_prompt)

        logger.info(
            "【GraphRAG】提取器初始化 | model=%s | api_url=%s | timeout_ms=%d | "
            "entity_types=%d | relation_types=%d",
            llm_model, self._api_url, self._timeout_ms,
            len(self._entity_type_set), len(self._relation_type_set),
        )

    @property
    def is_available(self) -> bool:
        """判断 LLM 是否已配置，未配置时跳过图提取。"""
        return bool(self._model and not self._model.startswith("placeholder-") and self._api_url)

    async def extract(
        self,
        chunks: list[dict],
        kb_id: str,
        item_id: str,
        graph_config: dict | None = None,
    ) -> tuple[list[dict], list[dict], list[dict]]:
        """从分块列表提取实体、关系和实体-分块链接。

        Args:
            chunks: 分块列表，每项含 chunk_id, chunk_text, title, kb_id 等
            kb_id: 知识库 ID
            item_id: 文档 item_id
            graph_config: 可选，运行时覆盖实体/关系类型配置（来自 KB ext_attrs.graphConfig）

        Returns:
            (entities, relations, entity_chunk_links) 三元组：
            - entities: [{"name", "type", "description", "kb_id"}, ...]
            - relations: [{"from_name", "from_type", "to_name", "to_type",
                           "relation", "confidence", "evidence", "kb_id"}, ...]
            - entity_chunk_links: [{"entity_name", "entity_type", "chunk_id",
                                    "chunk_text", "confidence", "kb_id",
                                    "item_id"}, ...]
        """
        if not self.is_available:
            logger.warning("【GraphRAG】LLM 未配置，跳过实体提取")
            return [], [], []

        if not chunks:
            return [], [], []

        # ── 运行时 graphConfig 覆盖（KB 级配置优先于初始化默认值）──
        if graph_config and (graph_config.get("entityTypes") or graph_config.get("relationTypes")):
            entity_types = graph_config.get("entityTypes") or _DEFAULT_ENTITY_TYPES
            relation_types = graph_config.get("relationTypes") or _DEFAULT_RELATION_TYPES
            extra_prompt = graph_config.get("extractionPromptExtra", "")
            entity_type_set: set[str] = {et["type"] for et in entity_types}
            relation_type_set: set[str] = {rt["relation"] for rt in relation_types}
            system_prompt = _build_system_prompt(entity_types, relation_types, extra_prompt)
            logger.debug(
                "【GraphRAG】extract 使用运行时 graphConfig | entity_types=%s | relation_types=%s",
                list(entity_type_set), list(relation_type_set),
            )
        else:
            entity_type_set = self._entity_type_set
            relation_type_set = self._relation_type_set
            system_prompt = self._system_prompt

        # 合并相邻 chunk 减少 API 调用，但限制单次文本长度
        chunk_batches = self._batch_chunks(chunks, max_chars=8000)

        all_entities: list[dict] = []
        all_relations: list[dict] = []
        all_links: list[dict] = []
        seen_entities: set[tuple[str, str]] = set()  # (name, type)

        for batch_idx, batch in enumerate(chunk_batches):
            doc_text = self._build_extraction_text(batch)
            prompt_chars = len(doc_text)
            try:
                extracted = await self._extract_from_text(doc_text, system_prompt)
            except Exception as exc:
                exc_type = type(exc).__name__
                exc_msg = str(exc) or "(no message)"
                # ReadTimeout 等 httpx 异常可能 str 为空，补充分类信息
                extra = ""
                if hasattr(exc, "request"):
                    req = exc.request
                    extra += f" | req_method={req.method} | req_url={str(req.url)[:200]}"
                timeout_cfg = getattr(exc, "timeout", None)
                if timeout_cfg is not None:
                    extra += f" | exc_timeout={timeout_cfg}"
                logger.warning(
                    "【GraphRAG】批次 %d/%d 提取失败，跳过 | exc_type=%s | error=%s | "
                    "prompt_chars=%d | timeout_ms=%d%s",
                    batch_idx + 1, len(chunk_batches),
                    exc_type, exc_msg[:300],
                    prompt_chars, self._timeout_ms,
                    extra,
                )
                continue

            if not extracted:
                logger.warning(
                    "【GraphRAG】批次 %d/%d 未提取到有效结果，跳过",
                    batch_idx + 1, len(chunk_batches),
                )
                continue

            # 收集 batch 中所有 chunk_id
            batch_chunk_ids = {c["chunk_id"] for c in batch}

            # 处理提取的实体（去重，用配置的类型校验）
            batch_entity_map: dict[tuple[str, str], dict] = {}
            for ent in extracted.get("entities", []):
                name = (ent.get("name") or "").strip()
                etype = (ent.get("type") or "").strip()
                if not name or etype not in entity_type_set:
                    continue
                key = (name, etype)
                if key not in seen_entities:
                    seen_entities.add(key)
                    batch_entity_map[key] = {
                        "name": name,
                        "type": etype,
                        "description": (ent.get("description") or "").strip()[:500],
                        "kb_id": kb_id,
                    }

            all_entities.extend(batch_entity_map.values())

            # 处理关系（用配置的类型校验）
            for rel in extracted.get("relations", []):
                from_name = (rel.get("from_name") or "").strip()
                from_type = (rel.get("from_type") or "").strip()
                to_name = (rel.get("to_name") or "").strip()
                to_type = (rel.get("to_type") or "").strip()
                relation = (rel.get("relation") or "").strip()
                if not all([from_name, from_type, to_name, to_type, relation]):
                    continue
                if from_type not in entity_type_set or to_type not in entity_type_set:
                    continue
                if relation not in relation_type_set:
                    continue
                all_relations.append({
                    "from_name": from_name,
                    "from_type": from_type,
                    "to_name": to_name,
                    "to_type": to_type,
                    "relation": relation,
                    "confidence": float(rel.get("confidence", 0.7)),
                    "evidence": (rel.get("evidence") or "")[:500],
                    "kb_id": kb_id,
                })

            # 处理实体-分块链接（实体出现在哪些 chunk 中）
            for ent_key, ent in batch_entity_map.items():
                name, etype = ent_key
                for c in batch:
                    # 检查实体名是否出现在 chunk 文本中（大小写不敏感）
                    if name.lower() in c.get("chunk_text", "").lower():
                        all_links.append({
                            "entity_name": name,
                            "entity_type": etype,
                            "chunk_id": c["chunk_id"],
                            "chunk_text": c.get("chunk_text", "")[:2000],
                            "confidence": 1.0,
                            "kb_id": kb_id,
                            "item_id": item_id,
                        })

            logger.info(
                "【GraphRAG】批次 %d/%d 提取完成 | entities=%d | relations=%d",
                batch_idx + 1, len(chunk_batches),
                len(batch_entity_map), len(extracted.get("relations", [])),
            )

        logger.info(
            "【GraphRAG】全量提取完成 | total_entities=%d | total_relations=%d | links=%d",
            len(all_entities), len(all_relations), len(all_links),
        )
        return all_entities, all_relations, all_links

    def normalize_entities(
        self,
        entities: list[dict],
        relations: list[dict],
        links: list[dict],
    ) -> tuple[list[dict], list[dict], list[dict]]:
        """实体归一化合并（纯规则，无 LLM 调用）。

        同类型、归一化后同名的实体合并为一个 canonical 实体（保留描述最长者），
        并同步改写 relations/links 中的实体引用，最后按合并后的 key 去重。
        用于减少图谱中"订单服务 / OrderService / 订单系统"这类重复节点。

        返回 (entities, relations, links)。未发生合并时返回原列表。
        """
        if not entities:
            return entities, relations, links

        # 归一化：小写、去空白与连接符、循环去除常见中英文后缀
        _SUFFIXES = ("服务", "系统", "平台", "模块", "service", "system", "platform")

        def _norm(name: str) -> str:
            s = (name or "").strip().lower()
            s = re.sub(r"[\s_\-]+", "", s)
            changed = True
            while changed:
                changed = False
                for suf in _SUFFIXES:
                    if s.endswith(suf) and len(s) > len(suf):
                        s = s[: -len(suf)]
                        changed = True
            return s

        # 按 (type, norm) 分组
        groups: dict[tuple[str, str], list[dict]] = {}
        for ent in entities:
            norm = _norm(ent.get("name", ""))
            if not norm:
                continue
            groups.setdefault((ent.get("type", ""), norm), []).append(ent)

        merged_entities: list[dict] = []
        name_map: dict[tuple[str, str], str] = {}
        for ents in groups.values():
            if len(ents) == 1:
                merged_entities.append(ents[0])
                continue
            canonical = max(ents, key=lambda e: len(e.get("description") or ""))
            canonical_name = canonical["name"]
            merged_desc = " ".join(
                e.get("description") or "" for e in ents if e.get("description")
            ).strip()
            if merged_desc:
                canonical["description"] = merged_desc[:500]
            merged_entities.append(canonical)
            for e in ents:
                if e["name"] != canonical_name:
                    name_map[(e["name"], e["type"])] = canonical_name

        if not name_map:
            return entities, relations, links

        # 改写关系与链接引用，并去重
        for rel in relations:
            rel["from_name"] = name_map.get((rel.get("from_name"), rel.get("from_type")), rel.get("from_name"))
            rel["to_name"] = name_map.get((rel.get("to_name"), rel.get("to_type")), rel.get("to_name"))

        # 同步改写实体-分块链接，避免链接指向被合并掉的旧实体名导致 MENTIONED_IN 缺失
        for link in links:
            link["entity_name"] = name_map.get(
                (link.get("entity_name"), link.get("entity_type")), link.get("entity_name")
            )

        seen_rel: set[tuple] = set()
        dedup_relations = []
        for rel in relations:
            key = (
                rel.get("from_name"), rel.get("from_type"),
                rel.get("to_name"), rel.get("to_type"), rel.get("relation"),
            )
            if key not in seen_rel:
                seen_rel.add(key)
                dedup_relations.append(rel)

        seen_link: set[tuple] = set()
        dedup_links = []
        for link in links:
            key = (link.get("entity_name"), link.get("entity_type"), link.get("chunk_id"))
            if key not in seen_link:
                seen_link.add(key)
                dedup_links.append(link)

        logger.info(
            "【GraphRAG】实体归一化合并 | before=%d after=%d merged_pairs=%d",
            len(entities), len(merged_entities), len(name_map),
        )
        return merged_entities, dedup_relations, dedup_links

    def _build_extraction_text(self, chunks: list[dict]) -> str:
        """将多个 chunk 拼接为 LLM 输入文本，标注 chunk_id。"""
        parts: list[str] = []
        for c in chunks:
            cid = c.get("chunk_id", "")
            title = c.get("title") or c.get("section_title") or ""
            text = c.get("chunk_text") or ""
            header = f"[chunk:{cid}]"
            if title:
                header += f" {title}"
            parts.append(f"{header}\n{text}")
        return "\n\n".join(parts)

    @staticmethod
    def _batch_chunks(chunks: list[dict], max_chars: int = 8000) -> list[list[dict]]:
        """将 chunks 分批，每批总字符数不超过 max_chars。"""
        batches: list[list[dict]] = []
        current_batch: list[dict] = []
        current_chars = 0
        for c in chunks:
            c_len = len(c.get("chunk_text", ""))
            if current_batch and current_chars + c_len > max_chars:
                batches.append(current_batch)
                current_batch = []
                current_chars = 0
            current_batch.append(c)
            current_chars += c_len
        if current_batch:
            batches.append(current_batch)
        return batches if batches else [[]]

    async def _extract_from_text(self, text: str, system_prompt: str | None = None) -> dict | None:
        """调用 LLM 从文本中提取实体和关系。

        Args:
            text: 输入文本
            system_prompt: 可选，覆盖实例级别的 system prompt（用于运行时 graphConfig）
        """
        import httpx

        prompt = system_prompt or self._system_prompt
        timeout = max(self._timeout_ms / 1000, 30.0)
        async with httpx.AsyncClient(timeout=timeout) as client:
            headers = {"Content-Type": "application/json"}
            if self._api_key:
                headers["Authorization"] = f"Bearer {self._api_key}"
            payload = {
                "model": self._model,
                "messages": [
                    {"role": "system", "content": prompt},
                    {"role": "user", "content": text},
                ],
                "max_tokens": 16384,
                "temperature": 0.1,  # 低温度保证稳定输出
            }
            response = await client.post(self._api_url, json=payload, headers=headers)
            if response.status_code != 200:
                error_body = response.text[:500]
                logger.error(
                    "【GraphRAG】LLM API 返回非200 | status=%d | body=%s",
                    response.status_code, error_body,
                )
                return None
            resp_data = response.json()

        # 提取 LLM 返回的文本
        choices = resp_data.get("choices", [])
        if not choices:
            logger.warning(
                "【GraphRAG】LLM 返回无 choices | resp_keys=%s | resp_preview=%.500s",
                list(resp_data.keys()) if resp_data else [],
                str(resp_data)[:500],
            )
            return None
        content = choices[0].get("message", {}).get("content", "")
        if not content:
            # 完整诊断：打印 choice[0] 全文 + usage 信息
            choice0 = choices[0]
            finish_reason = choice0.get("finish_reason", "?")
            message = choice0.get("message") or {}
            msg_keys = list(message.keys())
            msg_content_raw = repr(message) if message else "null"
            index = choice0.get("index", "?")
            # usage 信息（token 用量）
            usage = resp_data.get("usage", {})
            prompt_tokens = usage.get("prompt_tokens", "?")
            completion_tokens = usage.get("completion_tokens", "?")
            total_tokens = usage.get("total_tokens", "?")
            # 请求的 prompt 长度
            prompt_chars = len(text) if text else 0
            logger.warning(
                "【GraphRAG】LLM 返回空 content | finish_reason=%s | index=%s | msg_keys=%s | "
                "prompt_chars=%d | prompt_tokens=%s | completion_tokens=%s | total_tokens=%s | "
                "message=%s",
                finish_reason, index, msg_keys,
                prompt_chars, prompt_tokens, completion_tokens, total_tokens,
                msg_content_raw[:800],
            )
            return None

        return self._parse_json_response(content)

    @staticmethod
    def _parse_json_response(content: str) -> dict | None:
        """健壮解析 LLM JSON 输出（去掉可能的 markdown 包裹）。"""
        # 移除可能的 markdown 代码块包裹
        content = content.strip()
        if content.startswith("```json"):
            content = content[7:]
        elif content.startswith("```"):
            content = content[3:]
        if content.endswith("```"):
            content = content[:-3]
        content = content.strip()

        try:
            return json.loads(content)
        except json.JSONDecodeError:
            # 尝试用正则提取 JSON 对象
            m = re.search(r'\{[\s\S]*"entities"[\s\S]*"relations"[\s\S]*\}', content)
            if m:
                try:
                    return json.loads(m.group(0))
                except json.JSONDecodeError:
                    pass
            logger.warning(
                "【GraphRAG】JSON 解析失败 | content_preview=%.500s",
                content.replace("\n", " "),
            )
            return None
