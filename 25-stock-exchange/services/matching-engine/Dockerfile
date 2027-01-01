# syntax=docker/dockerfile:1.7
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
ENV GRADLE_OPTS="-Dorg.gradle.daemon=false -Dorg.gradle.workers.max=2 -Dorg.gradle.jvmargs=-Xmx384m"
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
COPY src/main src/main
RUN --mount=type=cache,id=exchange-gradle,sharing=locked,target=/root/.gradle ./gradlew --no-daemon installDist -q

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app && mkdir /data && chown app /data
COPY --from=build /src/build/install/matching-engine/lib /app/lib
USER 10001
VOLUME /data
EXPOSE 9000 9001 9100
# AlwaysPreTouch: the operating system hands out memory at the start and not in the middle of an order.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC -XX:+AlwaysPreTouch -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-cp", "/app/lib/*", "com.jkbootup.exchange.EngineMain"]
