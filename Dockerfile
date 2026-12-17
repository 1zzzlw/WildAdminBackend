FROM eclipse-temurin:17-jre

WORKDIR /app

ENV SPRING_PROFILES_ACTIVE=docker \
    WILD_NACOS_PORT=8848

RUN mkdir -p /app/storage /app/logs \
    && chown 10001:10001 /app/storage /app/logs

# 将 Maven repackage 生成的可执行 JAR 放在 Dockerfile 同目录。
COPY wild-business-1.0-SNAPSHOT.jar /app/wild-business.jar

USER 10001:10001
EXPOSE 7000 7001

ENTRYPOINT ["java", "-jar", "/app/wild-business.jar"]
