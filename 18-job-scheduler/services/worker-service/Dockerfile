# syntax=docker/dockerfile:1.7
# One small image for the worker and for the demo target; the argument decides which.
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon dependencies -q > /dev/null
COPY src src
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon installDist -x test

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app
COPY --from=build /src/build/install/worker-service/lib /app
USER 10001
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=50 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-cp", "/app/*", "com.jkbootup.scheduler.worker.Main"]
CMD ["worker"]
