import pytest
from unittest.mock import AsyncMock

from app.worker.ingest.graph_extract_worker import GraphExtractWorker


def 工作器() -> GraphExtractWorker:
    worker = GraphExtractWorker.__new__(GraphExtractWorker)
    worker._api_url = "https://model.invalid/v1/chat/completions"
    worker._model = "graph-model"
    worker._api_key = ""
    worker._timeout_ms = 300000
    worker._entity_type_set = {"系统", "规则"}
    worker._relation_type_set = {"依赖"}
    worker._system_prompt = "默认提示词"
    return worker


@pytest.mark.anyio
async def test_未配置模型时应安全跳过图谱提取():
    worker = 工作器()
    worker._model = "placeholder-llm"

    assert await worker.extract([{"chunk_id": "c1", "chunk_text": "积分系统"}], "kb-1", "item-1") == ([], [], [])


@pytest.mark.anyio
async def test_应过滤非法类型并按实体和分块建立关系():
    worker = 工作器()
    worker._extract_from_text = AsyncMock(return_value={
        "entities": [
            {"name": "积分系统", "type": "系统", "description": "积分规则平台"},
            {"name": "无效实体", "type": "未知类型"},
        ],
        "relations": [
            {
                "from_name": "积分系统", "from_type": "系统",
                "to_name": "积分规则", "to_type": "规则",
                "relation": "依赖", "confidence": "0.9", "evidence": "规则说明",
            },
            {
                "from_name": "积分系统", "from_type": "系统",
                "to_name": "无效实体", "to_type": "未知类型", "relation": "依赖",
            },
        ],
    })

    entities, relations, links = await worker.extract(
        [
            {"chunk_id": "c1", "chunk_text": "积分系统根据积分规则发放积分", "title": "规则"},
            {"chunk_id": "c2", "chunk_text": "其他内容"},
        ],
        "kb-1",
        "item-1",
    )

    assert entities == [{
        "name": "积分系统", "type": "系统", "description": "积分规则平台", "kb_id": "kb-1",
    }]
    assert relations == [{
        "from_name": "积分系统", "from_type": "系统",
        "to_name": "积分规则", "to_type": "规则",
        "relation": "依赖", "confidence": 0.9, "evidence": "规则说明", "kb_id": "kb-1",
    }]
    assert links == [{
        "entity_name": "积分系统", "entity_type": "系统", "chunk_id": "c1",
        "chunk_text": "积分系统根据积分规则发放积分", "confidence": 1.0,
        "kb_id": "kb-1", "item_id": "item-1",
    }]


@pytest.mark.anyio
async def test_单个批次失败不得丢弃其他批次的图谱结果():
    worker = 工作器()
    worker._extract_from_text = AsyncMock(side_effect=[
        RuntimeError("模型服务暂时不可用"),
        {"entities": [{"name": "积分规则", "type": "规则"}], "relations": []},
    ])
    chunks = [
        {"chunk_id": "c1", "chunk_text": "甲" * 5000},
        {"chunk_id": "c2", "chunk_text": "积分规则" * 1000},
    ]

    entities, relations, links = await worker.extract(chunks, "kb-1", "item-1")

    assert worker._extract_from_text.await_count == 2
    assert entities == [{"name": "积分规则", "type": "规则", "description": "", "kb_id": "kb-1"}]
    assert relations == []
    assert len(links) == 1
    assert links[0]["chunk_id"] == "c2"


@pytest.mark.anyio
async def test_运行时图谱配置应覆盖默认类型并传给模型调用():
    worker = 工作器()
    worker._extract_from_text = AsyncMock(return_value={
        "entities": [{"name": "会员", "type": "角色"}],
        "relations": [],
    })
    config = {
        "entityTypes": [{"type": "角色", "description": "系统角色"}],
        "relationTypes": [{"relation": "负责", "description": "职责关系"}],
        "extractionPromptExtra": "只提取会员角色。",
    }

    entities, relations, links = await worker.extract(
        [{"chunk_id": "c1", "chunk_text": "会员负责积分兑换"}], "kb-1", "item-1", config
    )

    assert entities[0]["type"] == "角色"
    assert relations == []
    assert links[0]["entity_name"] == "会员"
    system_prompt = worker._extract_from_text.await_args.args[1]
    assert "角色" in system_prompt
    assert "负责" in system_prompt
    assert "只提取会员角色。" in system_prompt


def test_应解析代码块和嵌入文本中的图谱JSON():
    fenced = """```json
{"entities": [{"name": "积分系统"}], "relations": []}
```"""
    embedded = "模型输出： {\"entities\": [], \"relations\": []} 完成"

    assert GraphExtractWorker._parse_json_response(fenced)["entities"][0]["name"] == "积分系统"
    assert GraphExtractWorker._parse_json_response(embedded) == {"entities": [], "relations": []}
    assert GraphExtractWorker._parse_json_response("不是 JSON") is None


def test_实体归一化应改写关系和链接并去重():
    worker = 工作器()
    entities = [
        {"name": "积分系统", "type": "系统", "description": "短描述"},
        {"name": "积分平台", "type": "系统", "description": "这是较长的积分平台描述"},
    ]
    relations = [
        {"from_name": "积分系统", "from_type": "系统", "to_name": "规则", "to_type": "规则", "relation": "依赖"},
        {"from_name": "积分平台", "from_type": "系统", "to_name": "规则", "to_type": "规则", "relation": "依赖"},
    ]
    links = [
        {"entity_name": "积分系统", "entity_type": "系统", "chunk_id": "c1"},
        {"entity_name": "积分平台", "entity_type": "系统", "chunk_id": "c1"},
        {"entity_name": "积分系统", "entity_type": "系统", "chunk_id": "c2"},
    ]

    normalized_entities, normalized_relations, normalized_links = worker.normalize_entities(entities, relations, links)

    assert len(normalized_entities) == 1
    assert normalized_entities[0]["name"] == "积分平台"
    assert len(normalized_relations) == 1
    assert normalized_relations[0]["from_name"] == "积分平台"
    # 归一化后 link 的 entity_name 必须同步改写，且同 chunk 同实体去重、不同 chunk 保留
    assert len(normalized_links) == 2
    assert {link["entity_name"] for link in normalized_links} == {"积分平台"}
    assert {link["chunk_id"] for link in normalized_links} == {"c1", "c2"}
