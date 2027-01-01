# syntax=docker/dockerfile:1.7
# The context is the folder services/:  docker build -f catalog-api/Dockerfile -t distributed-cache/catalog-api services
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY cache-client cache-client
COPY cache-node cache-node
COPY catalog-api catalog-api
WORKDIR /src/catalog-api
ENV GRADLE_OPTS="-Dorg.gradle.jvmargs=-Xmx384m -Dorg.gradle.workers.max=2"
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon bootJar -q \
 && java -Djarmode=tools -jar build/libs/catalog-api-0.1.0.jar extract --layers --launcher --destination /extracted

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app
WORKDIR /app
COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/snapshot-dependencies/ ./
COPY --from=build /extracted/application/ ./
USER 10001
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
