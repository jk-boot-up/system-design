# syntax=docker/dockerfile:1.7
# Build: docker build -t metrics-monitoring/metrics-server .
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
COPY src/main src/main
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx384m installDist -q

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app && mkdir -p /data && chown 10001 /data
WORKDIR /app
COPY --from=build /src/build/install/metrics-server/lib lib
USER 10001
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
# exec form: the JVM is process 1 and gets SIGTERM itself, so the shutdown hook closes the store.
ENTRYPOINT ["java", "-cp", "lib/*", "com.jkbootup.metrics.server.Main"]
