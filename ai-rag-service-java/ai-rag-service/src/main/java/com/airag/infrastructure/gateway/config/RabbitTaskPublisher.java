package com.airag.infrastructure.gateway.config;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 轻量 MQ 发送器：只做一件事——把 task_code 投递到 rag.task.exchange。
 *
 * <p>刻意不用 Spring AMQP 抽象（见 RabbitTaskConfig 类注释）。连接工厂开启自动恢复，
 * 每次发送用短连接（fire-and-forget 频率低，足够；如未来量级上来可改连接池）。</p>
 *
 * <p>发送失败抛 IOException/RuntimeException，由调用方 PythonServiceGateway 降级到 HTTP，
 * 再失败由 TaskCompensationScheduler 兜底。</p>
 */
public class RabbitTaskPublisher {

    private static final Logger LOGGER = LoggerFactory.getLogger(RabbitTaskPublisher.class);

    private final ConnectionFactory factory;

    public RabbitTaskPublisher(ConnectionFactory factory) {
        this.factory = factory;
    }

    /**
     * 投递任务编码。
     *
     * @param taskCode 任务编码（对应 kb_task.task_code）
     * @param ttlMs    消息存活毫秒数，超时未消费则进 DLQ
     */
    public void publish(String taskCode, String ttlMs) throws IOException, TimeoutException {
        try (Connection conn = factory.newConnection(); Channel ch = conn.createChannel()) {
            AMQP.BasicProperties props = new AMQP.BasicProperties.Builder()
                    .contentType("text/plain")
                    .deliveryMode(2) // persistent
                    .expiration(ttlMs)
                    .build();
            ch.basicPublish(
                    RabbitTaskConfig.TASK_EXCHANGE,
                    RabbitTaskConfig.TASK_ROUTING_KEY,
                    props,
                    taskCode.getBytes(StandardCharsets.UTF_8));
            LOGGER.info("【MQ投递】成功 | taskCode={}", taskCode);
        }
    }
}
