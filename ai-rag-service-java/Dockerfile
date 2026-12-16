# AI-RAG Java Service
# 多阶段构建：Maven 打包 → JRE 运行
FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /build

# 先复制 pom，利用 Docker 层缓存加速依赖下载
COPY pom.xml .
COPY ai-rag-common/pom.xml ai-rag-common/
COPY ai-rag-dao/pom.xml ai-rag-dao/
COPY ai-rag-service/pom.xml ai-rag-service/
COPY ai-rag-framework/pom.xml ai-rag-framework/
COPY ai-rag-web/pom.xml ai-rag-web/
RUN mvn -B -ntp dependency:go-offline -Dexec.skip=true || true

COPY . .
RUN mvn -B -ntp clean package -DskipTests -Dexec.skip=true

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

RUN addgroup -S airag && adduser -S airag -G airag

COPY --from=builder /build/ai-rag-web/target/*.jar app.jar

RUN chown -R airag:airag /app
USER airag

EXPOSE 8080

ENV JAVA_OPTS="-Xms512m -Xmx1024m -XX:+UseG1GC"

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
