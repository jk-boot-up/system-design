# syntax=docker/dockerfile:1.7
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY src/main/java java
RUN mkdir classes && javac -d classes $(find java -name '*.java') \
 && jar --create --file app.jar --main-class com.jkbootup.hotel.payments.PaymentSimulator -C classes .

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app && mkdir /data && chown app /data
COPY --from=build /src/app.jar /app.jar
USER 10001
VOLUME /data
EXPOSE 8090
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=50 -XX:+UseSerialGC"
ENTRYPOINT ["java", "-jar", "/app.jar"]
