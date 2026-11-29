# AeroTrack backend: build the jar in a Maven image, run it on a small JRE image as a non-root user.
# Tests are not run here (they need Docker for Testcontainers); CI runs them before images are built.

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline || true
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -DskipTests package \
    && cp target/aerotrack-backend-*.jar /app.jar

FROM eclipse-temurin:21-jre
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system app && useradd --system --gid app --home-dir /app app
WORKDIR /app
COPY --from=build /app.jar app.jar
USER app
# UTC: see decision D-013. Heap: at most 75% of the container's memory limit.
ENV TZ=UTC \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -Duser.timezone=UTC" \
    SPRING_PROFILES_ACTIVE=db,prod
EXPOSE 8081
HEALTHCHECK --interval=15s --timeout=3s --start-period=90s --retries=4 \
    CMD curl -fsS http://localhost:8081/actuator/health/liveness || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
