# syntax=docker/dockerfile:1.7
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN --mount=type=cache,id=adclicks-gradle,target=/root/.gradle ./gradlew --no-daemon dependencies -q > /dev/null
COPY src/main src/main
RUN --mount=type=cache,id=adclicks-gradle,target=/root/.gradle ./gradlew --no-daemon bootJar -q \
 && java -Djarmode=tools -jar build/libs/click-collector-0.1.0.jar extract --layers --launcher --destination /extracted

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app && mkdir /spill && chown app /spill
WORKDIR /app
COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/snapshot-dependencies/ ./
COPY --from=build /extracted/application/ ./
USER 10001
EXPOSE 8080
# About 170 to 200 MB are needed outside the heap: classes, compiled code, threads, network buffers, and for moments the compiler itself.
ENV MALLOC_ARENA_MAX=2 MALLOC_MMAP_THRESHOLD_=65536 MALLOC_TRIM_THRESHOLD_=131072
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=38 -Djdk.nio.maxCachedBufferSize=65536 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
