# Stage 1: Build with Gradle and JDK 21 (pinned image version)
FROM gradle:8.5-jdk21-alpine AS build
WORKDIR /workspace
COPY build.gradle settings.gradle ./
COPY gradle ./gradle
COPY gradlew ./
RUN gradle --no-daemon dependencies || true
COPY src ./src
RUN gradle --no-daemon clean bootJar -x test

# Stage 2: Minimal JRE 21 runtime (no build tools, non-root user)
FROM eclipse-temurin:21.0.5_11-jre-alpine
RUN addgroup -g 10001 -S appgroup && adduser -u 10001 -S appuser -G appgroup
WORKDIR /app
COPY --from=build /workspace/build/libs/ph-med-choice-api-gateway-*.jar /app/app.jar
RUN chown -R 10001:10001 /app
USER 10001:10001
EXPOSE 8080
ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -Djava.security.egd=file:/dev/./urandom"
HEALTHCHECK --interval=30s --timeout=5s --start-period=35s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8080/actuator/health/readiness || exit 1
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
