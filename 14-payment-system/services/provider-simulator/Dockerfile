# syntax=docker/dockerfile:1.7
# Plain JDK HTTP server, no framework: starts in a fraction of a second and needs little memory; its books grow with the load.
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon dependencies -q > /dev/null
COPY src src
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon installDist -x test -q

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app
COPY --from=build /src/build/install/provider-simulator/lib /app/lib
USER 10001
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=50 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-cp", "/app/lib/*", "com.jkbootup.payment.provider.ProviderSimulator"]
