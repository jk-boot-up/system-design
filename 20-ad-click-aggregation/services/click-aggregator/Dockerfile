# syntax=docker/dockerfile:1.7
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN --mount=type=cache,id=adclicks-gradle,target=/root/.gradle ./gradlew --no-daemon dependencies -q > /dev/null
COPY src/main src/main
RUN --mount=type=cache,id=adclicks-gradle,target=/root/.gradle ./gradlew --no-daemon installDist -q

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app
WORKDIR /app
COPY --from=build /src/build/install/click-aggregator/lib ./lib
USER 10001
EXPOSE 8080
# About 170 to 200 MB are needed outside the heap: classes, compiled code, threads, network buffers, and for moments the compiler itself.
ENV MALLOC_ARENA_MAX=2 MALLOC_MMAP_THRESHOLD_=65536 MALLOC_TRIM_THRESHOLD_=131072
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=38 -Djdk.nio.maxCachedBufferSize=65536 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
# The arguments choose the role: none for the stream, "replay …" for a replay.
ENTRYPOINT ["java", "-cp", "/app/lib/*", "com.jkbootup.adclicks.aggregator.Main"]
