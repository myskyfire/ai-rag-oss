from dataclasses import dataclass, field
from enum import StrEnum
from typing import Any


class TaskType(StrEnum):
    SYNC = "sync"
    PARSE = "parse"
    CHUNK = "chunk"
    REEMBED = "embed"
    INDEX = "index"
    REINDEX = "reindex"
    DELETE_INDEX = "delete_index"
    CLEANUP = "cleanup"
    ROLLBACK = "rollback"
    PREVIEW = "preview"
    SUMMARY = "summary"
    CHUNK_QUESTION = "chunk_question"


class TaskStatus(StrEnum):
    PENDING = "pending"
    PROCESSING = "processing"
    SUCCESS = "success"
    FAILED = "failed"
    CANCELED = "canceled"


@dataclass(slots=True)
class TaskRecord:
    task_code: str
    task_type: TaskType
    item_id: str | None = None
    file_id: str | None = None
    payload: dict[str, Any] = field(default_factory=dict)
    task_status: TaskStatus = TaskStatus.PENDING
    retry_count: int = 0
    max_retry_count: int = 3
    worker_id: str | None = None
    error_code: str | None = None
    error_message: str | None = None
    heartbeat_at: str | None = None
    next_retry_time: str | None = None

    @classmethod
    def from_dict(cls, payload: dict[str, Any]) -> "TaskRecord":
        return cls(
            task_code=payload["task_code"],
            task_type=TaskType(payload["task_type"]),
            item_id=payload.get("item_id"),
            file_id=payload.get("file_id"),
            payload=payload.get("payload", {}),
            task_status=TaskStatus(payload.get("task_status", TaskStatus.PENDING.value)),
            retry_count=int(payload.get("retry_count", 0)),
            max_retry_count=int(payload.get("max_retry_count", 3)),
            worker_id=payload.get("worker_id"),
            error_code=payload.get("error_code"),
            error_message=payload.get("error_message"),
            heartbeat_at=payload.get("heartbeat_at"),
            next_retry_time=payload.get("next_retry_time"),
        )

    def to_dict(self) -> dict[str, Any]:
        return {
            "task_code": self.task_code,
            "task_type": self.task_type.value,
            "item_id": self.item_id,
            "file_id": self.file_id,
            "payload": self.payload,
            "task_status": self.task_status.value,
            "retry_count": self.retry_count,
            "max_retry_count": self.max_retry_count,
            "worker_id": self.worker_id,
            "error_code": self.error_code,
            "error_message": self.error_message,
            "heartbeat_at": self.heartbeat_at,
            "next_retry_time": self.next_retry_time,
        }
