# syntax=docker/dockerfile:1.7
# Build: docker build -t object-storage/storage-node .
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
COPY src/main src/main
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon jar

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app && mkdir /data && chown 10001 /data
WORKDIR /app
COPY --from=build /src/build/libs/storage-node.jar ./
# Class-data-sharing archive: a node starts in well under a second and shares nothing it does not need.
RUN java -XX:ArchiveClassesAtExit=/app/node.jsa -XX:+UseSerialGC -jar storage-node.jar --self-check
USER 10001
VOLUME /data
EXPOSE 9000
# Less than half for the heap: compiled code, threads and network buffers live outside it. Java would also keep a copy of the largest buffer each thread
# ever wrote, outside the heap and for ever, so that is limited. Fewer memory pools of the C library give unused memory back sooner.
ENV MALLOC_ARENA_MAX=2
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=40 -Djdk.nio.maxCachedBufferSize=65536 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError -Dsun.net.httpserver.nodelay=true"
ENTRYPOINT ["java", "-XX:SharedArchiveFile=/app/node.jsa", "-Xshare:auto", "-jar", "storage-node.jar"]
