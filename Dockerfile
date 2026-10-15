# Многоступенчатая сборка. Текущий каталог — корень реактора Maven (см. docker-compose.yml).
# Сборка идёт в контейнере, поэтому на ВМ нужен только Docker.
ARG CACHE_BUST=1
FROM maven:3.9.16-eclipse-temurin-25 AS build
WORKDIR /build
COPY . .
# -am собирает зависимые модули реактора; контейнерные тесты не запускаются (нет Docker inside build).
RUN mvn -B -pl memory-app -am install -DskipTests

FROM eclipse-temurin:25-jre
WORKDIR /app
# ffmpeg — извлечение аудиодорожки из видео (канал «видео»).
RUN apt-get update \
 && apt-get install -y --no-install-recommends ffmpeg ca-certificates \
 && rm -rf /var/lib/apt/lists/*
# Запуск от непривилегированного пользователя.
RUN groupadd --system app && useradd --system --gid app app
COPY --from=build /build/memory-app/target/memory-app-0.1.0-SNAPSHOT.jar app.jar
USER app
EXPOSE 8080
ENV JAVA_OPTS=""
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]