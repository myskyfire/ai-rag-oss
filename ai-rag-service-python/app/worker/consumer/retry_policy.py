import logging
from datetime import datetime, timedelta

from app.worker.consumer.task_models import TaskRecord

logger = logging.getLogger(__name__)


class RetryPolicy:
    """任务重试策略：指数退避 + 可重试/永久失败分类。

    设计依据：ai-rag-doc/元数据体系与失败处理改造方案.md §3（借鉴 WeKnora Asynq
    指数退避 + 死信 + 区分可重试/永久失败）。

    - 退避公式：delay = base_delay_seconds * (backoff_multiplier ** (retry_count - 1))，
      封顶 max_delay_seconds。retry_count 从 1 起，故首次重试为 base。
      保持与历史线性实现在前两拍一致（base, base*2），第三拍起由线性转为指数。
    - 永久失败：内容缺失 / 额度耗尽 / 内容违规 / 格式不可解析 —— 不重试，直接进死信。
    - 可重试：限流(429) / 超时 / 网络抖动 —— 退避重试。未识别错误码默认可重试（保守）。
    """

    # 永久失败：重试无意义，只会空转（用户在 WeKnora 踩过的额度耗尽坑）
    _PERMANENT_ERROR_CODES = {
        "SOURCE_CONTENT_MISSING",
        "QUOTA_EXHAUSTED",
        "CONTENT_VIOLATION",
        "UNPARSEABLE_FORMAT",
        "INVALID_CREDENTIALS",
    }
    # 兼容旧字段名，外部如有引用仍可取到
    _NON_RETRYABLE_ERROR_CODES = _PERMANENT_ERROR_CODES

    # 明确可重试的错误码（限流/超时/网络）；未命中任何集合时默认可重试
    _RETRYABLE_ERROR_CODES = {
        "RATE_LIMITED",
        "HTTP_429",
        "TIMEOUT",
        "NETWORK_ERROR",
        "SERVICE_UNAVAILABLE",
    }

    def __init__(
        self,
        base_delay_seconds: int = 30,
        max_delay_seconds: int = 300,
        backoff_multiplier: float = 2.0,
    ) -> None:
        self.base_delay_seconds = base_delay_seconds
        self.max_delay_seconds = max_delay_seconds
        self.backoff_multiplier = backoff_multiplier

    def compute_delay_seconds(self, retry_count: int) -> int:
        """按 retry_count 计算指数退避秒数，封顶 max_delay_seconds。"""
        exponent = max(retry_count - 1, 0)
        delay = self.base_delay_seconds * (self.backoff_multiplier ** exponent)
        return int(min(delay, self.max_delay_seconds))

    def schedule_next_retry(self, task: TaskRecord, now: datetime | None = None) -> str:
        current_time = now or datetime.now()
        delay_seconds = self.compute_delay_seconds(task.retry_count)
        next_retry_time = current_time + timedelta(seconds=delay_seconds)
        task.next_retry_time = next_retry_time.isoformat()
        logger.info(
            "【重试策略】已安排下次重试 | task_code=%s | 重试次数=%d/%d | 退避=%ds | 下次重试=%s",
            task.task_code, task.retry_count, task.max_retry_count, delay_seconds,
            task.next_retry_time,
        )
        return task.next_retry_time

    def is_permanent_failure(self, task: TaskRecord) -> bool:
        """是否为永久失败（不重试，直接进死信）。"""
        return task.error_code in self._PERMANENT_ERROR_CODES

    def should_retry(self, task: TaskRecord) -> bool:
        if self.is_permanent_failure(task):
            logger.warning(
                "【重试策略】永久失败，不重试 | task_code=%s | error_code=%s",
                task.task_code, task.error_code,
            )
            return False
        can_retry = task.retry_count < task.max_retry_count
        if not can_retry:
            logger.warning(
                "【重试策略】重试次数耗尽 | task_code=%s | 重试次数=%d/%d",
                task.task_code, task.retry_count, task.max_retry_count,
            )
        return can_retry

    @staticmethod
    def _naive(value: datetime) -> datetime:
        """归一化为 naive 本地时间，兼容带时区的测试注入与本地时间生产数据。"""
        return value.replace(tzinfo=None) if value.tzinfo is not None else value

    def is_retry_ready(self, task: TaskRecord, now: datetime | None = None) -> bool:
        if not task.next_retry_time:
            return True
        current_time = self._naive(now or datetime.now())
        retry_time = datetime.fromisoformat(task.next_retry_time)
        return self._naive(retry_time) <= current_time
