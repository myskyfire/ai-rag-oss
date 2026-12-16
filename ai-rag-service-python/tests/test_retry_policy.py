from datetime import UTC, datetime, timedelta

from app.worker.consumer.retry_policy import RetryPolicy
from app.worker.consumer.task_models import TaskRecord, TaskType


def test_retry_policy_schedules_exponential_next_retry() -> None:
    """指数退避：base=10, 第2拍=20（与历史线性一致），第3拍=40（线性则为30）。"""
    policy = RetryPolicy(base_delay_seconds=10, max_delay_seconds=200)
    now = datetime(2026, 6, 23, 10, 0, 0, tzinfo=UTC)

    task_r2 = TaskRecord(task_code="task-r2", task_type=TaskType.PARSE, retry_count=2)
    assert policy.schedule_next_retry(task_r2, now=now) == (now + timedelta(seconds=20)).isoformat()

    task_r3 = TaskRecord(task_code="task-r3", task_type=TaskType.PARSE, retry_count=3)
    assert policy.schedule_next_retry(task_r3, now=now) == (now + timedelta(seconds=40)).isoformat()


def test_retry_policy_first_retry_uses_base() -> None:
    policy = RetryPolicy(base_delay_seconds=30, max_delay_seconds=300)
    assert policy.compute_delay_seconds(1) == 30
    assert policy.compute_delay_seconds(2) == 60
    assert policy.compute_delay_seconds(3) == 120


def test_retry_policy_respects_max_cap() -> None:
    policy = RetryPolicy(base_delay_seconds=30, max_delay_seconds=100, backoff_multiplier=2.0)
    assert policy.compute_delay_seconds(10) == 100


def test_retry_policy_recognizes_ready_retry() -> None:
    policy = RetryPolicy(base_delay_seconds=10, max_delay_seconds=60)
    task = TaskRecord(task_code="task-r2", task_type=TaskType.PARSE)
    task.next_retry_time = datetime(2026, 6, 23, 10, 0, 0, tzinfo=UTC).isoformat()

    assert policy.is_retry_ready(task, now=datetime(2026, 6, 23, 10, 0, 1, tzinfo=UTC)) is True


def test_permanent_errors_are_not_retried() -> None:
    policy = RetryPolicy()
    for code in ["SOURCE_CONTENT_MISSING", "QUOTA_EXHAUSTED", "CONTENT_VIOLATION",
                 "UNPARSEABLE_FORMAT", "INVALID_CREDENTIALS"]:
        task = TaskRecord(task_code="t", task_type=TaskType.PARSE, retry_count=0, max_retry_count=3)
        task.error_code = code
        assert policy.is_permanent_failure(task) is True
        assert policy.should_retry(task) is False


def test_retryable_errors_and_unknown_retry() -> None:
    policy = RetryPolicy()
    task = TaskRecord(task_code="t", task_type=TaskType.PARSE, retry_count=0, max_retry_count=3)
    task.error_code = "RATE_LIMITED"
    assert policy.is_permanent_failure(task) is False
    assert policy.should_retry(task) is True
    # 未识别错误码默认可重试（保守）
    task.error_code = "SOMETHING_NEW"
    assert policy.should_retry(task) is True
