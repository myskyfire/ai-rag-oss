"""
雪花算法 ID 生成器（纯 Python 实现，兼容 MyBatis-Plus 雪花 ID 格式）。

格式: 1bit unused | 41bit timestamp | 10bit worker | 12bit sequence
输出: 19 位十进制数字（Java long 范围）
"""

import threading
import time

# 自定义起始时间戳 (2024-01-01 00:00:00 UTC)，避免 ID 过大
_EPOCH_MS = 1704067200000
_WORKER_ID_BITS = 10
_SEQUENCE_BITS = 12
_MAX_WORKER_ID = (1 << _WORKER_ID_BITS) - 1
_MAX_SEQUENCE = (1 << _SEQUENCE_BITS) - 1


class SnowflakeGenerator:
    """线程安全的雪花 ID 生成器。"""

    def __init__(self, worker_id: int = 1) -> None:
        if worker_id < 0 or worker_id > _MAX_WORKER_ID:
            raise ValueError(f"worker_id must be 0..{_MAX_WORKER_ID}")
        self._worker_id = worker_id
        self._sequence = 0
        self._last_timestamp = -1
        self._lock = threading.Lock()

    def next_id(self) -> int:
        """生成下一个唯一 ID。"""
        with self._lock:
            timestamp = int(time.time() * 1000)
            if timestamp < self._last_timestamp:
                # 时钟回拨，等待追上
                timestamp = self._wait_next_ms(self._last_timestamp)
            if timestamp == self._last_timestamp:
                self._sequence = (self._sequence + 1) & _MAX_SEQUENCE
                if self._sequence == 0:
                    timestamp = self._wait_next_ms(self._last_timestamp)
            else:
                self._sequence = 0
            self._last_timestamp = timestamp
            return ((timestamp - _EPOCH_MS) << (_WORKER_ID_BITS + _SEQUENCE_BITS)) | \
                   (self._worker_id << _SEQUENCE_BITS) | \
                   self._sequence

    @staticmethod
    def _wait_next_ms(last_timestamp: int) -> int:
        timestamp = int(time.time() * 1000)
        while timestamp <= last_timestamp:
            timestamp = int(time.time() * 1000)
        return timestamp


# 模块级默认生成器
_default_generator = SnowflakeGenerator(worker_id=1)


def next_id() -> int:
    """获取下一个雪花 ID。"""
    return _default_generator.next_id()
