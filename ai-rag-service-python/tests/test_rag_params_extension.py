"""测试本次新增参数扩展功能（feat/rag-params-extension 分支）"""

import pytest

from app.core.config import KnowledgeBaseRuntimeConfig
from app.worker.ingest.cleaner_service import CleanerService
from app.worker.ingest.code_entity_extractor import CodeEntityExtractor
from app.worker.ingest.metadata_extractor import MetadataExtractor


# ========== KnowledgeBaseRuntimeConfig raw_extra ==========

def test_runtime_config_raw_extra_captures_new_params():
    config = KnowledgeBaseRuntimeConfig(raw_extra={
        "code_entity_extraction": {"enabled": True},
        "cleaning_rules": {"inline_code": {"action": "keep_and_mark"}},
        "preserve_markers": ["✅", "⚠️", "❌"],
        "metadata_extraction": {"heading_path": {"enabled": True}},
    })
    assert config.raw_extra["code_entity_extraction"]["enabled"] is True
    assert config.raw_extra["cleaning_rules"]["inline_code"]["action"] == "keep_and_mark"
    assert config.raw_extra["preserve_markers"] == ["✅", "⚠️", "❌"]
    assert config.raw_extra["metadata_extraction"]["heading_path"]["enabled"] is True


# ========== CleanerService: inline_code protection ==========

@pytest.mark.anyio
async def test_cleaner_inline_code_keep_and_mark():
    cleaner = CleanerService()
    parsed = {"raw_text": "See `com/example/ContractController.java` for details.", "title": "test"}
    cleaning_rules = {"inline_code": {"action": "keep_and_mark", "marker": "code_entity"}}

    result = await cleaner.clean_document(parsed, cleaning_rules=cleaning_rules)
    # inline code should be preserved with backticks
    assert "`com/example/ContractController.java`" in result["cleaned_text"]
    # slashes and dots should not be stripped
    assert "com/example/ContractController.java" in result["cleaned_text"]


@pytest.mark.anyio
async def test_cleaner_inline_code_protection_without_config():
    cleaner = CleanerService()
    parsed = {"raw_text": "Call `SomeServiceImpl.process()` to start.", "title": "test"}

    # Without cleaning_rules, inline code backticks are removed by _replace_quotes
    result = await cleaner.clean_document(parsed)
    assert "SomeServiceImpl.process" in result["cleaned_text"]


@pytest.mark.anyio
async def test_cleaner_preserve_markers():
    cleaner = CleanerService()
    parsed = {"raw_text": "✅ 已确认: 这段逻辑已通过审核", "title": "test"}

    # Without preserve_markers, ✅ would be removed as decorative symbol
    result_no_preserve = await cleaner.clean_document(parsed)
    result_with_preserve = await cleaner.clean_document(
        parsed, preserve_markers=["✅", "⚠️", "❌"]
    )

    # With preserve_markers, ✅ should survive
    assert "✅" in result_with_preserve["cleaned_text"]


@pytest.mark.anyio
async def test_cleaner_separator_lines_removal():
    cleaner = CleanerService()
    parsed = {"raw_text": "# Title\n\nSome content\n\n---\n\nMore content", "title": "test"}

    # Default: separator lines are removed
    result_default = await cleaner.clean_document(parsed)
    assert "---" not in result_default["cleaned_text"]

    # With separator_lines.action = "keep"
    result_keep = await cleaner.clean_document(
        parsed,
        cleaning_rules={"separator_lines": {"action": "keep"}}
    )
    assert "---" in result_keep["cleaned_text"]


# ========== CodeEntityExtractor ==========

@pytest.mark.anyio
async def test_code_entity_extractor_file_path():
    extractor = CodeEntityExtractor()
    chunks = [
        {"chunk_text": "Controller: `contract-service/src/main/java/com/example/contract/controller/ContractInfoController.java`"},
        {"chunk_text": "No code here."},
    ]
    config = {
        "enabled": True,
        "patterns": [
            {
                "pattern": r"`([\w/\-]+\.java)`",
                "entity_type": "file_path",
                "extract_filename": True,
                "extract_module": True,
            }
        ],
    }

    result = await extractor.extract(chunks, config)
    assert len(result[0]["code_entities"]) >= 1
    entity = result[0]["code_entities"][0]
    assert entity["entity_type"] == "file_path"
    assert "ContractInfoController.java" in entity.get("filename", "")
    assert "contract-service" in entity.get("module", "")
    assert len(result[1]["code_entities"]) == 0


@pytest.mark.anyio
async def test_code_entity_extractor_class_name():
    extractor = CodeEntityExtractor()
    chunks = [
        {"chunk_text": "Service: `ContractInfoServiceImpl` handles the logic."}
    ]
    config = {
        "enabled": True,
        "patterns": [
            {
                "pattern": r"`([A-Z][a-zA-Z]+(ServiceImpl|Controller))`",
                "entity_type": "class_name",
            }
        ],
    }

    result = await extractor.extract(chunks, config)
    assert len(result[0]["code_entities"]) >= 1
    assert result[0]["code_entities"][0]["entity_type"] == "class_name"
    assert "ContractInfoServiceImpl" in result[0]["code_entities"][0]["full_match"]


@pytest.mark.anyio
async def test_code_entity_extractor_disabled():
    extractor = CodeEntityExtractor()
    chunks = [{"chunk_text": "`TestController.java`"}]
    config = {"enabled": False, "patterns": [{"pattern": r"`([\w]+\.java)`", "entity_type": "file_path"}]}

    result = await extractor.extract(chunks, config)
    assert result[0].get("code_entities") is None  # not populated when disabled


@pytest.mark.anyio
async def test_code_entity_extractor_none_config():
    extractor = CodeEntityExtractor()
    chunks = [{"chunk_text": "nothing"}]
    result = await extractor.extract(chunks, None)
    assert result is chunks  # returns unchanged


# ========== MetadataExtractor ==========

@pytest.mark.anyio
async def test_metadata_extractor_heading_path():
    extractor = MetadataExtractor()
    chunks = [
        {"chunk_no": 1, "section_title": "合同基础域", "chunk_text": "overview"},
        {"chunk_no": 2, "section_title": "合同处理", "chunk_text": "detail"},
        {"chunk_no": 3, "section_title": "合同处理", "chunk_text": "more detail"},
    ]
    config = {"heading_path": {"enabled": True, "delimiter": " > "}}

    result = await extractor.extract(chunks, config)
    assert result[0]["heading_path"] == "合同基础域"
    assert result[1]["heading_path"] == "合同基础域 > 合同处理"
    assert result[2]["heading_path"] == "合同基础域 > 合同处理"


@pytest.mark.anyio
async def test_metadata_extractor_tags_from_heading():
    extractor = MetadataExtractor()
    chunks = [
        {"chunk_no": 1, "section_title": "预付款比例规则", "chunk_text": "预付款规则说明"},
    ]
    config = {"tags": {"from_heading": True}}

    result = await extractor.extract(chunks, config)
    tags = result[0].get("tags", [])
    # 中文连续字符串被 re.findall 匹配为一个完整词
    assert len(tags) >= 1
    assert "预付款比例规则" in tags


@pytest.mark.anyio
async def test_metadata_extractor_custom_keywords():
    extractor = MetadataExtractor()
    chunks = [
        {"chunk_no": 1, "section_title": "概述", "chunk_text": "合同履约流程包含审批环节"},
    ]
    config = {"tags": {"custom_keywords": ["合同", "履约", "审批"]}}

    result = await extractor.extract(chunks, config)
    tags = result[0].get("tags", [])
    assert "合同" in tags
    assert "履约" in tags
    assert "审批" in tags


@pytest.mark.anyio
async def test_metadata_extractor_status_markers():
    extractor = MetadataExtractor()
    chunks = [
        {"chunk_no": 1, "section_title": "Test", "chunk_text": "✅ 已确认的规则"},
        {"chunk_no": 2, "section_title": "Test2", "chunk_text": "⚠️ 待确认的内容"},
        {"chunk_no": 3, "section_title": "Test3", "chunk_text": "无标记的普通文本"},
    ]
    config = {
        "status_markers": {
            "patterns": [
                {"pattern": "✅.*", "value": "confirmed"},
                {"pattern": "⚠️.*", "value": "pending"},
            ],
            "field_name": "confidence",
        }
    }

    result = await extractor.extract(chunks, config)
    assert result[0].get("metadata", {}).get("confidence") == "confirmed"
    assert result[1].get("metadata", {}).get("confidence") == "pending"
    assert result[2].get("metadata", {}).get("confidence") is None


@pytest.mark.anyio
async def test_metadata_extractor_none_config():
    extractor = MetadataExtractor()
    chunks = [{"chunk_no": 1, "section_title": "x", "chunk_text": "y"}]
    result = await extractor.extract(chunks, None)
    assert result is chunks


# ========== CleanerService integration test ==========

@pytest.mark.anyio
async def test_cleaner_full_tech_doc_pipeline():
    """模拟技术文档的完整清洗流程：inline code 保护 + preserve_markers + separator 移除"""
    cleaner = CleanerService()
    parsed = {
        "raw_text": (
            "# 合同履约模块设计\n\n"
            "✅ 已确认: 本模块通过 `ContractPerformServiceImpl.java` 实现。\n\n"
            "---\n\n"
            "调用路径: `contract-service/src/main/java/.../ContractPerformServiceImpl.java`\n\n"
            "⚠️ 待确认: 资金流转逻辑\n\n"
            "❌ 未覆盖: 退款场景"
        ),
        "title": "合同履约模块设计",
    }

    result = await cleaner.clean_document(
        parsed,
        cleaning_rules={
            "inline_code": {"action": "keep_and_mark", "marker": "code_entity"},
            "separator_lines": {"action": "remove"},
        },
        preserve_markers=["✅", "⚠️", "❌"],
    )

    text = result["cleaned_text"]
    # 1. inline code preserved
    assert "`ContractPerformServiceImpl.java`" in text
    assert "`contract-service/src/main/java/.../ContractPerformServiceImpl.java`" in text
    # 2. markers preserved
    assert "✅" in text
    assert "⚠️" in text
    assert "❌" in text
    # 3. separator line removed
    assert "---" not in text
    # 4. title preserved
    assert "合同履约模块设计" in text
