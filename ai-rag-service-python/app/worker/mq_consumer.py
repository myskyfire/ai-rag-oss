"""RabbitMQ 任务消费者（可选通道）。

设计依据：
- RAG二期MQ迁移方案与改造评估.md — 双轨制：MQ 负责即时触发，MySQL(kb_task) 仍是任务真相
- RAG无MQ与MQ选型评估及接口风险矩阵.md — 双轨并存、可随时回退

要点：
1. 仅在 RAG_TASK_DRIVER=rabbitmq 时由 main.py 启动；默认 http 模式本模块完全不加载。
2. 复用 TaskConsumer.consume()（Redis 锁 + 状态机 claim 去重），与旧 /tasks/notify
   HTTP 通道并存也不会重复执行——同一个 task_code 两个通道进来，只有一个能抢到锁。
3. 消息体只有 task_code（与 HTTP 一致），consumer 自行查 kb_task 拿到完整 payload。
4. 消费成功 ack；失败按 Redis 锁/状态机返回决定：可重试则 nack(requeue=True)，
   终态/不可重试则 reject(requeue=False) 落 DLQ，避免坏消息无限重投。
5. aio-pika 为可选依赖：仅在 rabbitmq 模式 import，默认部署不要求安装。
"""

import asyncio
import logging

from app.core.config import load_settings

logger = logging.getLogger(__name__)


class MqTaskConsumer:
    """封装 RabbitMQ 连接、声明、消费循环；对外只暴露 start()/stop()。"""

    def __init__(self) -> None:
        self._settings = load_settings().mq
        self._connection = None
        self._channel = None
        self._consumer_tag = None
        self._task_consumer = None
        self._stopping = False

    async def _build_task_consumer(self):
        # 延迟导入，避免默认 http 部署强依赖 MQ 场景下的重型对象初始化
        from app.worker.consumer.task_consumer import TaskConsumer
        return TaskConsumer()

    async def _declare_topology(self, channel):
        """声明 exchange/queue/binding，与 Java RabbitTaskConfig 完全对齐（幂等）。"""
        from aio_pika import ExchangeType

        exchange = await channel.declare_exchange(
            self._settings.exchange, ExchangeType.DIRECT, durable=True
        )
        queue = await channel.declare_queue(
            self._settings.queue,
            durable=True,
            arguments={
                "x-dead-letter-exchange": self._settings.exchange,
                "x-dead-letter-routing-key": self._settings.dlq,
            },
        )
        await queue.bind(exchange, routing_key=self._settings.routing_key)
        await channel.declare_queue(self._settings.dlq, durable=True)
        await channel.declare_exchange(f"{self._settings.exchange}.dlx", ExchangeType.DIRECT, durable=True)
        dlq = await channel.get_queue(self._settings.dlq)
        await dlq.bind(await channel.get_exchange(f"{self._settings.exchange}.dlx"), routing_key=self._settings.dlq)
        return exchange, queue

    async def _handle_message(self, message) -> None:
        """消费单条消息：查任务 → 复用 consume → 按结果 ack / nack / reject。"""
        task_code = message.body.decode("utf-8", errors="replace").strip()
        logger.info("【MQ消费】收到消息 | task_code=%s", task_code)
        try:
            payload = await self._task_consumer._mysql_client.get_task(task_code)
            if payload is None:
                logger.warning("【MQ消费】任务不存在，丢弃 | task_code=%s", task_code)
                await message.reject(requeue=False)
                return

            from app.worker.consumer.task_models import TaskRecord
            task = TaskRecord.from_dict(payload)

            # 终态任务直接 ack（幂等：HTTP 通道可能已处理过）
            if task.task_status.value in ("success", "failed", "cancelled"):
                logger.info("【MQ消费】跳过终态任务 | task_code=%s | status=%s",
                            task.task_code, task.task_status.value)
                await message.ack()
                return

            result = await self._task_consumer.consume(task)
            reason = result.get("reason") if isinstance(result, dict) else None
            status = result.get("taskStatus") if isinstance(result, dict) else None

            # 抢锁失败/正在执行：说明另一通道或另一 worker 在处理，ack 掉避免重复投递
            if reason in ("lock_not_acquired", "redis_lock_unavailable") or status == "skipped":
                logger.info("【MQ消费】重复触发已跳过 | task_code=%s | reason=%s", task_code, reason)
                await message.ack()
                return

            await message.ack()
            logger.info("【MQ消费】完成 | task_code=%s | status=%s", task_code, status)
        except Exception:
            logger.exception("【MQ消费】执行异常 | task_code=%s", task_code)
            # 异常交回队列重投；超过重试上限由 RabbitMQ 的 x-dead-letter 落 DLQ
            await message.nack(requeue=False)

    async def start(self) -> None:
        """启动 consumer；任何失败只告警不阻断主服务启动（fail-soft）。"""
        try:
            import aio_pika
        except ImportError:
            logger.error("【MQ消费】aio-pika 未安装，MQ 通道不可用；请 pip install aio-pika 或切回 driver=http")
            return

        try:
            self._task_consumer = await self._build_task_consumer()
            self._connection = await aio_pika.connect_robust(
                self._settings.url,
                client_properties={"connection_name": "airag-python-task-consumer"},
            )
            self._channel = await self._connection.channel()
            await self._channel.set_qos(prefetch_count=self._settings.prefetch_count)
            _, queue = await self._declare_topology(self._channel)
            await queue.consume(self._handle_message, consumer_tag=self._settings.consumer_tag)
            logger.info("【MQ消费】已启动 | queue=%s | prefetch=%d",
                        self._settings.queue, self._settings.prefetch_count)
        except Exception:
            logger.exception("【MQ消费】启动失败（降级为无 MQ，任务仍由 Scheduler/HTTP 通道兜底）")

    async def stop(self) -> None:
        """优雅停止：取消订阅并关闭连接。"""
        self._stopping = True
        try:
            if self._channel and not self._channel.is_closed:
                await self._channel.close()
            if self._connection and not self._connection.is_closed:
                await self._connection.close()
            logger.info("【MQ消费】已停止")
        except Exception:
            logger.exception("【MQ消费】停止时异常")
