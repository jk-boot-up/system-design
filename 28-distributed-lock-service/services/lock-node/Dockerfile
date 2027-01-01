# syntax=docker/dockerfile:1.7
# Build: docker build -t distributed-lock-service/lock-node:0.1.0 .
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
COPY --from=build /src/build/install/lock-node/lib ./lib
USER 10001
# The lock table needs a few megabytes. The heap shares the limit of the container with compiled code, threads and the working memory of the compiler, about
# 100 MB in all. With more heap the leader reached 192 MB under load, stood still while the system looked for memory, and lost its place.
ENV MALLOC_ARENA_MAX=2
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=33 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
VOLUME /data
EXPOSE 8080 7000
ENTRYPOINT ["java", "-cp", "lib/*", "com.jkbootup.locks.node.NodeMain"]
