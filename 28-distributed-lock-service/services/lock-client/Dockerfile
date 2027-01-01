# syntax=docker/dockerfile:1.7
# Build: docker build -t distributed-lock-service/lock-client:0.1.0 .
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon dependencies -q > /dev/null
COPY src src
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon installDist -x test

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app && mkdir /data && chown 10001 /data
WORKDIR /app
COPY --from=build /src/build/install/lock-client/lib ./lib
USER 10001
# Heap, compiled code and threads share the limit of the container. At 60 percent they came within 2 MB of it under load.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=45 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-cp", "lib/*", "com.jkbootup.locks.cli.Main"]
