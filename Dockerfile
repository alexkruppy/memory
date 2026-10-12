# Отдельный контейнер сборки: текущий каталог — корень реактора (см. docker-compose.yml)
FROM maven:3.9.9-eclipse-temurin-25 AS build
WORKDIR /build
COPY . .
RUN mvn -B -pl memory-app -am install -DskipTests

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /build/memory-app/target/memory-app-0.1.0-SNAPSHOT.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]