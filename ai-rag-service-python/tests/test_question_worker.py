import pytest

from app.worker.ingest.question_worker import QuestionWorker


def test_parse_array_accepts_plain_and_fenced_json():
    assert QuestionWorker._parse_array('["问题一？", "问题二？"]') == ["问题一？", "问题二？"]
    assert QuestionWorker._parse_array('```json\n["问题一？"]\n```') == ["问题一？"]
    assert QuestionWorker._parse_array('前缀 ["问题一？"] 后缀') == ["问题一？"]
    assert QuestionWorker._parse_array("not json") is None
    assert QuestionWorker._parse_array('{"a":1}') is None


def test_normalize_compacts_whitespace():
    assert QuestionWorker.normalize("  如何  配置  权限？ ") == "如何 配置 权限？"


def test_filter_drops_generic_short_and_duplicates():
    raw = [
        "如何配置知识库权限？",
        "这个文档讲了什么",  # 泛化黑名单且短
        "怎么?",  # 太短
        "如何配置知识库权限？",  # 归一化后重复
        "系统支持哪些模型？",
    ]
    out = QuestionWorker._filter_and_clean(raw, max_questions=5, existing=[])
    assert "如何配置知识库权限？" in out
    assert "系统支持哪些模型？" in out
    assert len(out) == 2


def test_filter_respects_existing_and_max():
    raw = ["如何配置权限？", "如何重置密码？", "如何导出数据？"]
    out = QuestionWorker._filter_and_clean(raw, max_questions=2, existing=["如何配置权限？"])
    assert out == ["如何重置密码？", "如何导出数据？"]


def test_filter_requires_question_marker():
    out = QuestionWorker._filter_and_clean(["配置权限的步骤", "如何配置权限？"], 5, [])
    assert out == ["如何配置权限？"]


@pytest.mark.asyncio
async def test_generate_empty_content_returns_failure():
    worker = QuestionWorker()
    result = await worker.generate("")
    assert result["ok"] is False
    assert result["error_code"] == "EMPTY_CONTENT"
