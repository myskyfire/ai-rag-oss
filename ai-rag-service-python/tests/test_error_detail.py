"""失败原因脱敏上报测试。"""

from app.worker.consumer.task_consumer import _safe_error_detail


def test_keeps_real_error_message():
    result = _safe_error_detail(Exception("httpx.ConnectTimeout: timed out connecting to model service"))
    assert "ConnectTimeout" in result
    assert "timed out" in result


def test_masks_bearer_token():
    result = _safe_error_detail(Exception("模型调用失败: Bearer sk-abc123SECRETtokenXYZ 认证失败"))
    assert "sk-abc123SECRETtokenXYZ" not in result
    assert "***" in result
    assert "认证失败" in result


def test_masks_api_key_query_param():
    result = _safe_error_detail(Exception("请求 https://api.example.com/v1?api_key=SUPERSECRET123 返回 401"))
    assert "SUPERSECRET123" not in result
    assert "401" in result


def test_empty_exception_uses_fallback():
    assert _safe_error_detail(Exception("")) == "任务执行失败"


def test_truncates_long_message():
    result = _safe_error_detail(Exception("x" * 500))
    assert len(result) <= 300
