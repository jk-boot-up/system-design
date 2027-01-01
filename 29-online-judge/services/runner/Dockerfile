# syntax=docker/dockerfile:1.7
# Two images from one build:
#   docker build --target agent   -t online-judge/agent:0.1.0 .      talks to judge-service, has no compiler and starts nothing
#   docker build --target sandbox -t online-judge/sandbox:0.1.0 .    compiles and runs submissions, has no network and no secrets
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN --mount=type=cache,id=online-judge-gradle,target=/root/.gradle ./gradlew --no-daemon dependencies -q > /dev/null
COPY src/main src/main
RUN --mount=type=cache,id=online-judge-gradle,target=/root/.gradle ./gradlew --no-daemon installDist -x test

FROM eclipse-temurin:25-jre AS agent
RUN groupadd --gid 10001 judge && useradd --system --uid 10001 --gid 10001 judge && install -d -m 0750 -o root -g 10001 /link
COPY --from=build /src/build/install/runner/lib /opt/judge/lib
USER 10001:10001
EXPOSE 8081
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=50 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-cp", "/opt/judge/lib/*", "com.jkbootup.judge.runner.agent.Agent"]

FROM eclipse-temurin:25-jdk AS sandbox
# After this step no file in the image can raise a program's rights: every set-user-id and set-group-id bit is removed.
RUN apt-get update && apt-get install -y --no-install-recommends python3 && rm -rf /var/lib/apt/lists/* \
 && find / -xdev -type f -perm /6000 -exec chmod a-s {} + \
 && groupadd --gid 10001 judge && install -d -m 0750 -o root -g 10001 /link && install -d -m 0711 /box
COPY --from=build /src/build/install/runner/lib/runner-0.1.0.jar /opt/judge/runner.jar
COPY sandbox/launch.sh /opt/judge/launch.sh
# User 0 without rights: the deployment leaves it only "set user id" and "set group id", which it uses to step down for each program.
USER 0:0
ENTRYPOINT ["java", "-Xms24m", "-Xmx64m", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-XX:-UsePerfData", "-XX:+ExitOnOutOfMemoryError", "-cp", "/opt/judge/runner.jar", "com.jkbootup.judge.runner.sandbox.Sandbox"]
