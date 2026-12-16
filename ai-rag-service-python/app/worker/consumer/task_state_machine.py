import logging

from app.worker.consumer.task_models import TaskRecord, TaskStatus


logger = logging.getLogger(__name__)


class InvalidTaskTransitionError(ValueError):
    pass


class TaskStateMachine:
    _ALLOWED_TRANSITIONS: dict[TaskStatus, set[TaskStatus]] = {
        TaskStatus.PENDING: {TaskStatus.PROCESSING, TaskStatus.CANCELED},
        TaskStatus.PROCESSING: {TaskStatus.SUCCESS, TaskStatus.FAILED, TaskStatus.CANCELED},
        TaskStatus.FAILED: {TaskStatus.PENDING},
        TaskStatus.SUCCESS: set(),
        TaskStatus.CANCELED: set(),
    }

    def claim(self, task: TaskRecord, worker_id: str) -> TaskRecord:
        self.transition(task, TaskStatus.PROCESSING)
        task.worker_id = worker_id
        logger.info("【任务状态机】任务已认领 | task_code=%s | worker_id=%s", task.task_code, worker_id)
        return task

    def succeed(self, task: TaskRecord) -> TaskRecord:
        self.transition(task, TaskStatus.SUCCESS)
        task.error_code = None
        task.error_message = None
        logger.info("【任务状态机】任务标记为成功 | task_code=%s", task.task_code)
        return task

    def fail(self, task: TaskRecord, error_code: str, error_message: str) -> TaskRecord:
        self.transition(task, TaskStatus.FAILED)
        task.retry_count += 1
        task.error_code = error_code
        task.error_message = error_message
        logger.warning(
            "【任务状态机】任务标记为失败 | task_code=%s | retry_count=%d/%d | error_code=%s",
            task.task_code, task.retry_count, task.max_retry_count, error_code,
        )
        return task

    def retry(self, task: TaskRecord) -> TaskRecord:
        if task.retry_count >= task.max_retry_count:
            logger.error(
                "【任务状态机】重试次数耗尽 | task_code=%s | retry_count=%d/%d",
                task.task_code, task.retry_count, task.max_retry_count,
            )
            raise InvalidTaskTransitionError("task exceeded max retry count")
        self.transition(task, TaskStatus.PENDING)
        task.worker_id = None
        logger.info("【任务状态机】任务重置为pending | task_code=%s", task.task_code)
        return task

    def cancel(self, task: TaskRecord) -> TaskRecord:
        self.transition(task, TaskStatus.CANCELED)
        logger.info("【任务状态机】任务已取消 | task_code=%s", task.task_code)
        return task

    def transition(self, task: TaskRecord, new_status: TaskStatus) -> None:
        allowed = self._ALLOWED_TRANSITIONS[task.task_status]
        if new_status not in allowed:
            logger.error(
                "【任务状态机】非法状态转换 | task_code=%s | from=%s | to=%s",
                task.task_code, task.task_status.value, new_status.value,
            )
            raise InvalidTaskTransitionError(
                f"invalid transition: {task.task_status} -> {new_status}"
            )
        logger.info(
            "【任务状态机】状态转换 | task_code=%s | from=%s | to=%s",
            task.task_code, task.task_status.value, new_status.value,
        )
        task.task_status = new_status
