# Один Dockerfile для всех сервисов. Сервис выбирается аргументом SERVICE (см. docker-compose.yml).
# Этап build одинаков для всех сервисов, поэтому Docker собирает его один раз и берёт из кэша.

# ---------- Этап 1: сборка всех модулей Maven ----------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY common/pom.xml common/
COPY ticket-service/pom.xml ticket-service/
COPY seat-service/pom.xml seat-service/
COPY payment-service/pom.xml payment-service/
COPY notification-service/pom.xml notification-service/
COPY common/src common/src
COPY ticket-service/src ticket-service/src
COPY seat-service/src seat-service/src
COPY payment-service/src payment-service/src
COPY notification-service/src notification-service/src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -DskipTests package

# ---------- Этап 2: запуск выбранного сервиса ----------
FROM eclipse-temurin:21-jre
ARG SERVICE
COPY --from=build /build/${SERVICE}/target/app.jar /app.jar
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -Dstdout.encoding=UTF-8"
ENTRYPOINT ["java", "-jar", "/app.jar"]
