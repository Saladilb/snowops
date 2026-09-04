FROM maven:3.9.11-eclipse-temurin-17-alpine AS build
WORKDIR /workspace
COPY pom.xml .
RUN mvn -q -DskipTests dependency:go-offline
COPY src src
RUN mvn -q package

FROM eclipse-temurin:17-jre-alpine
RUN apk add --no-cache curl tar \
    && addgroup -S snowops \
    && adduser -S -G snowops -h /app snowops \
    && mkdir -p /app /var/lib/snowops/media \
    && chown -R snowops:snowops /app /var/lib/snowops
WORKDIR /app
COPY --from=build --chown=snowops:snowops /workspace/target/snowops-backend-0.44.0.jar app.jar
USER snowops
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/app.jar"]
