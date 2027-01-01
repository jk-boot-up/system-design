# syntax=docker/dockerfile:1.7
# Build: docker build -t object-storage/object-gateway .
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon dependencies -q > /dev/null
COPY src src
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon bootJar -x test \
 && java -Djarmode=tools -jar build/libs/object-gateway-*.jar extract --layers --launcher --destination /extracted

FROM eclipse-temurin:25-jre AS cds
WORKDIR /app
COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/snapshot-dependencies/ ./
COPY --from=build /extracted/application/ ./
# Training run for the class-data-sharing archive: faster start-up for autoscaled pods.
RUN java -XX:+UseSerialGC -XX:ArchiveClassesAtExit=app.jsa -Dspring.context.exit=onRefresh \
    org.springframework.boot.loader.launch.JarLauncher || true

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app
WORKDIR /app
COPY --from=cds /app ./
USER 10001
EXPOSE 8080 8081
# About 200 MB are needed outside the heap: classes, compiled code, threads, and for moments the compiler itself. Java would also keep a copy of the largest
# buffer each thread ever wrote, outside the heap and for ever, so that is limited. And the C library is told to have few pools and to give freed memory back at once.
ENV MALLOC_ARENA_MAX=2 MALLOC_MMAP_THRESHOLD_=65536 MALLOC_TRIM_THRESHOLD_=131072
ENV SERVER_PORT=8080 JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=31 -Djdk.nio.maxCachedBufferSize=65536 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError -Dsun.net.inetaddr.ttl=5"
ENTRYPOINT ["sh", "-c", "exec java $( [ -f app.jsa ] && echo -XX:SharedArchiveFile=app.jsa ) org.springframework.boot.loader.launch.JarLauncher"]
