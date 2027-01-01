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
# The rest is for classes, compiled code, threads and network buffers, and for the page cache, which a queue lives on.
ENV MALLOC_ARENA_MAX=2 MALLOC_MMAP_THRESHOLD_=65536 MALLOC_TRIM_THRESHOLD_=131072
ENV PATH="/app/bin:$PATH" JAVA_OPTS="-XX:MaxRAMPercentage=45 -Djdk.nio.maxCachedBufferSize=262144 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
USER 10001
VOLUME /data
EXPOSE 9092 8080
ENTRYPOINT ["queue"]
CMD ["node"]
