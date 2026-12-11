# Этап 1: сборка jar с помощью Maven
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY src ./src
RUN mvn -q -DskipTests package

# Этап 2: запуск jar
FROM eclipse-temurin:21-jre
COPY --from=build /app/target/app.jar /app.jar
ENTRYPOINT ["java", "-Dstdout.encoding=UTF-8", "-jar", "/app.jar"]
