# syntax=docker/dockerfile:1.7
# Build: docker build -t web-search-engine/search-service .
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon dependencies -q > /dev/null
COPY src src
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon bootJar -x test \
 && java -Djarmode=tools -jar build/libs/search-service-*.jar extract --layers --launcher --destination /extracted

FROM eclipse-temurin:25-jre AS cds
WORKDIR /app
COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/snapshot-dependencies/ ./
COPY --from=build /extracted/application/ ./
# Training run for the class-data-sharing archive: faster start-up for autoscaled pods.
RUN SEARCH_ROLE=root SEARCH_REPLICAS=http://a,http://b SEARCH_INTERNAL_TOKEN=training-run-only-token SEARCH_ADMIN_TOKEN=training-run-only-token \
    java -XX:ArchiveClassesAtExit=app.jsa -XX:+UseSerialGC -Dspring.context.exit=onRefresh \
    org.springframework.boot.loader.launch.JarLauncher || true

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app && mkdir -p /data/index && chown -R 10001 /data
WORKDIR /app
COPY --from=cds /app ./
VOLUME /data/index
USER 10001
EXPOSE 8080
# About 170 to 200 MB are needed outside the heap: classes, compiled code, threads, network buffers, and for moments the compiler itself.
ENV MALLOC_ARENA_MAX=2 MALLOC_MMAP_THRESHOLD_=65536 MALLOC_TRIM_THRESHOLD_=131072
ENV SERVER_PORT=8080 SEARCH_DIRECTORY=/data/index JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=40 -Djdk.nio.maxCachedBufferSize=65536 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["sh", "-c", "exec java $( [ -f app.jsa ] && echo -XX:SharedArchiveFile=app.jsa ) org.springframework.boot.loader.launch.JarLauncher"]
