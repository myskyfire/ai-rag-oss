package com.airag.infrastructure.gateway.config;

import com.rabbitmq.client.BuiltinExchangeType;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import java.io.IOException;
import java.net.URISyntaxException;
import java.security.KeyManagementException;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 任务驱动 MQ 通道——仅在 {@code rag.task.driver=rabbitmq} 时加载。
 *
 * <p>设计依据：{@code RAG二期MQ迁移方案与改造评估.md}、{@code RAG无MQ与MQ选型评估及接口风险矩阵.md}。
 * 默认部署（driver=http）本配置类不加载，不连 RabbitMQ，行为与无 MQ 版本完全一致。</p>
 *
 * <p>用 RabbitMQ 官方 amqp-client（AMQP 0-9-1）而非 spring-boot-starter-amqp：
 * Boot 4.2 的 starter 底层已换成 qpid protonj2（AMQP 1.0），与 Python 侧 aio-pika（0-9-1）协议不兼容。</p>
 *
 * <h3>拓扑</h3>
 * <ul>
 *   <li>业务 exchange: {@code rag.task.exchange}（direct, durable）</li>
 *   <li>主队列: {@code rag.task.ingest}（durable），x-dead-letter → DLX</li>
 *   <li>死信队列: {@code rag.task.dlq}（durable），绑定 DLX，作为失败消息的可观测/补偿入口</li>
 * </ul>
 *
 * <p>任务真相仍在 {@code kb_task} 表，MQ 只负责"即时触发"投递；
 * {@code TaskCompensationScheduler} 保留作安全网，消息丢失时仍由它兜底。</p>
 */
@Configuration
@ConditionalOnProperty(name = "rag.task.driver", havingValue = "rabbitmq")
public class RabbitTaskConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger(RabbitTaskConfig.class);

    public static final String TASK_EXCHANGE = "rag.task.exchange";
    public static final String TASK_QUEUE = "rag.task.ingest";
    public static final String TASK_ROUTING_KEY = "rag.task.ingest";
    public static final String DLX_EXCHANGE = "rag.task.exchange.dlx";
    public static final String DLQ_QUEUE = "rag.task.dlq";

    @Value("${spring.rabbitmq.host:localhost}")
    private String host;
    @Value("${spring.rabbitmq.port:5672}")
    private int port;
    @Value("${spring.rabbitmq.username:guest}")
    private String username;
    @Value("${spring.rabbitmq.password:guest}")
    private String password;
    @Value("${spring.rabbitmq.virtual-host:/}")
    private String virtualHost;

    /** 建立官方客户端连接工厂（仅 rabbitmq 模式构造）。 */
    private ConnectionFactory connectionFactory() {
        ConnectionFactory factory = new ConnectionFactory();
        factory.setHost(host);
        factory.setPort(port);
        factory.setUsername(username);
        factory.setPassword(password);
        factory.setVirtualHost(virtualHost);
        factory.setAutomaticRecoveryEnabled(true);
        factory.setNetworkRecoveryInterval(5000);
        return factory;
    }

    /**
     * 启动时声明 exchange/queue/binding（幂等）。失败只 WARN 不阻断启动——
     * 运行时 publish 会按需重试，Python consumer 侧也会声明同名拓扑。
     */
    @Bean
    public RabbitTaskTopology rabbitTaskTopology() {
        RabbitTaskTopology topology = new RabbitTaskTopology(connectionFactory());
        try {
            topology.declare();
            LOGGER.info("RabbitMQ topology declared | exchange={} | queue={} | dlq={}",
                    TASK_EXCHANGE, TASK_QUEUE, DLQ_QUEUE);
        } catch (Exception e) {
            LOGGER.warn("RabbitMQ topology declare failed; will retry on publish", e);
        }
        return topology;
    }

    /** 轻量发送器：持有连接工厂，按需开 channel 发消息，不引入 Spring AMQP 抽象。 */
    @Bean
    public RabbitTaskPublisher rabbitTaskPublisher() {
        return new RabbitTaskPublisher(connectionFactory());
    }

    /** 拓扑声明器。 */
    public static class RabbitTaskTopology {
        private final ConnectionFactory factory;

        RabbitTaskTopology(ConnectionFactory factory) {
            this.factory = factory;
        }

        public void declare() throws IOException, TimeoutException {
            try (Connection conn = factory.newConnection(); Channel ch = conn.createChannel()) {
                ch.exchangeDeclare(TASK_EXCHANGE, BuiltinExchangeType.DIRECT, true);
                ch.exchangeDeclare(DLX_EXCHANGE, BuiltinExchangeType.DIRECT, true);

                Map<String, Object> args = new HashMap<>();
                args.put("x-dead-letter-exchange", DLX_EXCHANGE);
                args.put("x-dead-letter-routing-key", DLQ_QUEUE);
                ch.queueDeclare(TASK_QUEUE, true, false, false, args);
                ch.queueDeclare(DLQ_QUEUE, true, false, false, null);

                ch.queueBind(TASK_QUEUE, TASK_EXCHANGE, TASK_ROUTING_KEY);
                ch.queueBind(DLQ_QUEUE, DLX_EXCHANGE, DLQ_QUEUE);
            }
        }
    }
}
