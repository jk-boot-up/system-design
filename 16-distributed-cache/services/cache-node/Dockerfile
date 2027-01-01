# syntax=docker/dockerfile:1.7
# The context is the folder services/, because the node is built together with the library next to it:
#   docker build -f cache-node/Dockerfile -t distributed-cache/cache-node services
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY cache-client cache-client
COPY cache-node cache-node
WORKDIR /src/cache-node
ENV GRADLE_OPTS="-Dorg.gradle.jvmargs=-Xmx384m -Dorg.gradle.workers.max=2"
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon installDist -q

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app
WORKDIR /app
COPY --from=build /src/cache-node/build/install/cache-node/lib ./
USER 10001
EXPOSE 7000 7100
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-cp", "/app/*", "com.jkbootup.cache.node.NodeMain"]
