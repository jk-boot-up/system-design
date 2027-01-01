# syntax=docker/dockerfile:1.7
# Build: docker build -t message-queue/broker:0.1.0 .
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon dependencies -q > /dev/null
COPY src src
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon installDist -x test

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app && mkdir /data && chown 10001 /data
COPY --from=build /src/build/install/queue /app
ENV PATH="/app/bin:$PATH" JAVA_OPTS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
USER 10001
VOLUME /data
EXPOSE 9092 8080
ENTRYPOINT ["queue"]
CMD ["node"]
