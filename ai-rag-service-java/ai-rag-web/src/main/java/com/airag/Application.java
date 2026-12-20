package com.airag;


import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.mybatis.spring.annotation.MapperScan;

import com.airag.application.notification.MailNotificationProperties;
import com.airag.infrastructure.gateway.config.MinioProperties;
import com.airag.infrastructure.gateway.config.ObjectStorageProperties;
import com.airag.infrastructure.gateway.config.MilvusProperties;
import com.airag.infrastructure.gateway.config.OpenSearchProperties;
import com.airag.infrastructure.gateway.config.PythonServiceProperties;
import com.airag.infrastructure.gateway.config.QdrantProperties;


/**
 * RAG 知识库平台 Spring Boot 应用入口。
 *
 * <p>设计依据：{@code RAG后端模块划分与服务边界设计文档.md}、{@code RAG部署架构与网络拓扑设计文档.md}</p>
 */
@SpringBootApplication
@EnableAsync
@EnableScheduling
@EnableFeignClients
@EnableConfigurationProperties({PythonServiceProperties.class, MinioProperties.class, ObjectStorageProperties.class, OpenSearchProperties.class, QdrantProperties.class, MilvusProperties.class, MailNotificationProperties.class})
@MapperScan("com.airag.infrastructure.mapper")
public class Application {

    public static void main(String[] args) {
        SpringApplication.run(Application.class);
    }
}
